package com.resumeai.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.tool.impl.EvidenceFactCheckerTool;
import com.resumeai.agent.tool.impl.FactGatedReportAssemblerTool;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.model.FactGatedReportModels;
import com.resumeai.agent.tool.model.ResumeDraftModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentToolHashing;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class A4FactGateToolContractTest {
    private static final ValidatorFactory VALIDATOR_FACTORY =
            Validation.buildDefaultValidatorFactory();
    private static final Validator BEAN_VALIDATOR =
            VALIDATOR_FACTORY.getValidator();
    private static final String RESUME_VERSION = "rv_" + "a".repeat(64);
    private static final String JD_VERSION = "jdv_" + "b".repeat(64);
    private static final String EVIDENCE_ID = "ev_" + "c".repeat(64);
    private static final AgentToolContext CONTEXT =
            new AgentToolContext(11L, 12L, "alice", 13L);

    private ObjectMapper objectMapper;
    private AgentToolRunner runner;
    private EvidenceFactCheckerTool factChecker;
    private FactGatedReportAssemblerTool reportAssembler;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        runner = new AgentToolRunner(
                BEAN_VALIDATOR,
                new AgentJsonSchemaValidator(objectMapper),
                new AgentArtifactCodec(objectMapper)
        );
        factChecker = new EvidenceFactCheckerTool();
        reportAssembler = new FactGatedReportAssemblerTool();
    }

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    @Test
    void shouldPassOnlyClaimsCoveredByResumeEvidence() {
        String supported = "负责 Java 微服务，压测达到 100 QPS，P99 68ms";
        var input = input(
                supported,
                List.of(supported),
                List.of()
        );

        ToolArtifactEnvelope<EvidenceFactCheckModels.Report> envelope =
                runner.run(
                        factChecker,
                        CONTEXT,
                        input,
                        List.of(101L, 102L, 103L),
                        RESUME_VERSION,
                        JD_VERSION
                );

        assertThat(envelope.toolName()).isEqualTo("evidence-fact-checker");
        assertThat(envelope.toolVersion()).isEqualTo("2.0.0");
        assertThat(envelope.data().passed()).isTrue();
        assertThat(envelope.data().claimReviews())
                .allMatch(review ->
                        review.verdict()
                                == EvidenceFactCheckModels.ClaimVerdict.RESUME_SUPPORTED
                                && review.evidenceIds().equals(List.of(EVIDENCE_ID))
                );
        assertThat(envelope.data().safeDraft().rewrittenHighlights())
                .containsExactly(supported);
    }

    @Test
    void mustNotPublishInflatedMetricOrUnseenTechnology() {
        var report = factChecker.execute(
                CONTEXT,
                input(
                        "负责 Java 微服务，压测达到 100 QPS，P99 68ms",
                        List.of(
                                "压测达到 1000 QPS",
                                "使用 Kafka 构建消息链路"
                        ),
                        List.of()
                )
        );

        assertThat(report.passed()).isFalse();
        assertThat(report.claimReviews())
                .filteredOn(review ->
                        review.claimType()
                                == EvidenceFactCheckModels.ClaimType.HIGHLIGHT)
                .allMatch(review ->
                        review.verdict()
                                == EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION
                                && review.evidenceIds().isEmpty()
                );
        assertThat(report.safeDraft().rewrittenHighlights()).isEmpty();
        assertThat(report.safeDraft().suggestions())
                .containsExactly("建议补充可核验的压测环境");
        assertThatThrownBy(() -> reportAssembler.execute(
                CONTEXT,
                reportInput(report)
        )).isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void staleConfirmationAndInventedSuggestionMustNotPassThrough() {
        var clean = factChecker.execute(
                CONTEXT,
                new EvidenceFactCheckModels.Input(
                        101L,
                        102L,
                        103L,
                        80,
                        evidenceSet(),
                        new ResumeDraftModels.Draft(
                                "负责 Java 微服务，压测达到 100 QPS，P99 68ms",
                                List.of(),
                                List.of("你已经具备 5 年 Kafka 经验"),
                                "DEEPSEEK",
                                80,
                                RESUME_VERSION,
                                JD_VERSION
                        ),
                        List.of()
                )
        );
        var stale = new EvidenceFactCheckModels.Confirmation(
                502L,
                1,
                "claim_" + "e".repeat(64),
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                "使用 Kafka",
                AgentToolHashing.sha256("使用 Kafka")
        );

        assertThat(clean.safeDraft().suggestions()).isEmpty();
        assertThatThrownBy(() -> factChecker.execute(
                CONTEXT,
                new EvidenceFactCheckModels.Input(
                        101L,
                        102L,
                        103L,
                        80,
                        evidenceSet(),
                        cleanDraft(),
                        List.of(stale)
                )
        )).isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void versionedUserAttestationCanResumeExactClaimWithoutInventingEvidence() {
        var first = factChecker.execute(
                CONTEXT,
                input(
                        "使用 Kafka 构建消息链路",
                        List.of(),
                        List.of()
                )
        );
        var pending = first.claimReviews().get(0);
        var confirmation = new EvidenceFactCheckModels.Confirmation(
                501L,
                1,
                pending.claimId(),
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                pending.text(),
                AgentToolHashing.sha256(pending.text())
        );

        var confirmed = factChecker.execute(
                CONTEXT,
                input(
                        pending.text(),
                        List.of(),
                        List.of(confirmation)
                )
        );
        ToolArtifactEnvelope<FactGatedReportModels.Report> finalEnvelope =
                runner.run(
                        reportAssembler,
                        CONTEXT,
                        reportInput(confirmed),
                        List.of(102L, 104L),
                        RESUME_VERSION,
                        JD_VERSION
                );

        assertThat(confirmed.passed()).isTrue();
        assertThat(confirmed.claimReviews().get(0).verdict())
                .isEqualTo(EvidenceFactCheckModels.ClaimVerdict.USER_CONFIRMED);
        assertThat(confirmed.claimReviews().get(0).evidenceIds()).isEmpty();
        assertThat(confirmed.claimReviews().get(0).confirmationId())
                .isEqualTo(501L);
        assertThat(finalEnvelope.data().optimizedSummary())
                .isEqualTo(pending.text());
        assertThat(finalEnvelope.data().claimReviews().get(0).confirmationVersion())
                .isEqualTo(1);
    }

    @Test
    void confirmationMustMatchExactClaimTextAndHash() {
        var first = factChecker.execute(
                CONTEXT,
                input("使用 Kafka 构建消息链路", List.of(), List.of())
        );
        var pending = first.claimReviews().get(0);
        var forged = new EvidenceFactCheckModels.Confirmation(
                501L,
                1,
                pending.claimId(),
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                "使用 Kafka 并达到 10000 QPS",
                AgentToolHashing.sha256("使用 Kafka 并达到 10000 QPS")
        );

        assertThatThrownBy(() -> factChecker.execute(
                CONTEXT,
                input(pending.text(), List.of(), List.of(forged))
        )).isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void confirmationSchemaMustAcceptMaximumLengthSummaryClaim() {
        String maximumSummary = "实".repeat(5_000);
        var first = factChecker.execute(
                CONTEXT,
                input(maximumSummary, List.of(), List.of())
        );
        var pending = first.claimReviews().get(0);
        var confirmation = new EvidenceFactCheckModels.Confirmation(
                501L,
                1,
                pending.claimId(),
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                pending.text(),
                AgentToolHashing.sha256(pending.text())
        );

        ToolArtifactEnvelope<EvidenceFactCheckModels.Report> confirmed =
                runner.run(
                        factChecker,
                        CONTEXT,
                        input(maximumSummary, List.of(), List.of(confirmation)),
                        List.of(101L, 102L, 103L),
                        RESUME_VERSION,
                        JD_VERSION
                );

        assertThat(confirmed.data().passed()).isTrue();
        assertThat(confirmed.data().safeDraft().optimizedSummary())
                .hasSize(5_000);
    }

    @Test
    void v2InputSchemasRejectAdditionalProperties() {
        assertAdditionalPropertyRejected(
                input(
                        "负责 Java 微服务，压测达到 100 QPS，P99 68ms",
                        List.of(),
                        List.of()
                ),
                AgentToolContracts.EVIDENCE_FACT_CHECKER
        );
        var report = factChecker.execute(
                CONTEXT,
                input(
                        "负责 Java 微服务，压测达到 100 QPS，P99 68ms",
                        List.of(),
                        List.of()
                )
        );
        assertAdditionalPropertyRejected(
                reportInput(report),
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        );
    }

    private EvidenceFactCheckModels.Input input(
            String summary,
            List<String> highlights,
            List<EvidenceFactCheckModels.Confirmation> confirmations
    ) {
        return new EvidenceFactCheckModels.Input(
                101L,
                102L,
                103L,
                80,
                evidenceSet(),
                new ResumeDraftModels.Draft(
                        summary,
                        highlights,
                        List.of("建议补充可核验的压测环境"),
                        "DEEPSEEK",
                        80,
                        RESUME_VERSION,
                        JD_VERSION
                ),
                confirmations
        );
    }

    private ResumeDraftModels.Draft cleanDraft() {
        return new ResumeDraftModels.Draft(
                "负责 Java 微服务，压测达到 100 QPS，P99 68ms",
                List.of(),
                List.of("建议补充可核验的压测环境"),
                "DEEPSEEK",
                80,
                RESUME_VERSION,
                JD_VERSION
        );
    }

    private ResumeEvidenceModels.EvidenceSet evidenceSet() {
        String source = "负责 Java 微服务，压测达到 100 QPS，P99 68ms";
        return new ResumeEvidenceModels.EvidenceSet(
                13L,
                RESUME_VERSION,
                "d".repeat(64),
                List.of(new ResumeEvidenceModels.Evidence(
                        EVIDENCE_ID,
                        ResumeEvidenceModels.EvidenceType.PROJECT,
                        "项目",
                        source,
                        AgentToolHashing.sha256(source),
                        0,
                        source.length(),
                        1,
                        1,
                        null,
                        List.of(
                                "java",
                                "microservice",
                                "qps",
                                "latency",
                                "number:100",
                                "number:68ms"
                        ),
                        List.of("100", "68ms")
                ))
        );
    }

    private FactGatedReportModels.Input reportInput(
            EvidenceFactCheckModels.Report report
    ) {
        return new FactGatedReportModels.Input(
                102L,
                104L,
                List.of("Java"),
                List.of("Kafka"),
                report
        );
    }

    private void assertAdditionalPropertyRejected(
            Object input,
            AgentToolContract contract
    ) {
        ObjectNode json = objectMapper.valueToTree(input);
        json.put("command", "A4_PRIVATE_CANARY");
        assertThatThrownBy(() -> new AgentJsonSchemaValidator(objectMapper)
                .validate(
                        json,
                        contract.inputSchemaResource(),
                        contract.inputSchema()
                ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageNotContaining("A4_PRIVATE_CANARY");
    }
}
