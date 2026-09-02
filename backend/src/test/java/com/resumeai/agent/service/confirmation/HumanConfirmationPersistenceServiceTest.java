package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.confirmation.HumanConfirmationJsonCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.agent.model.HumanConfirmationAnswerPayload;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.model.ResumeDraftModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.impl.EvidenceFactCheckerTool;
import com.resumeai.agent.tool.support.AgentToolHashing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HumanConfirmationPersistenceServiceTest {
    private HumanConfirmationMapper mapper;
    private HumanConfirmationPersistenceService service;
    private HumanConfirmationJsonCodec codec;

    @BeforeEach
    void setUp() {
        mapper = mock(HumanConfirmationMapper.class);
        codec = new HumanConfirmationJsonCodec(
                new ObjectMapper().findAndRegisterModules()
        );
        service = new HumanConfirmationPersistenceService(
                mapper,
                codec
        );
        when(mapper.findByRunAndStep(301L, 407L)).thenReturn(List.of());
        AtomicLong ids = new AtomicLong(500);
        when(mapper.insert(any(HumanConfirmationEntity.class)))
                .thenAnswer(invocation -> {
                    HumanConfirmationEntity entity =
                            invocation.getArgument(0);
                    entity.setId(ids.incrementAndGet());
                    return 1;
                });
    }

    @Test
    void shouldPersistOnlyPendingClaimsWithStableOwnershipAndVersion() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 30, 5, 0);

        int created = service.createPending(
                run(),
                step(),
                artifact(),
                report(false),
                now
        );

        assertThat(created).isEqualTo(2);
        ArgumentCaptor<HumanConfirmationEntity> captor =
                ArgumentCaptor.forClass(HumanConfirmationEntity.class);
        verify(mapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        assertThat(captor.getAllValues())
                .allSatisfy(entity -> {
                    assertThat(entity.getRunId()).isEqualTo(301L);
                    assertThat(entity.getStepId()).isEqualTo(407L);
                    assertThat(entity.getAssessmentArtifactId()).isEqualTo(701L);
                    assertThat(entity.getOwnerUsername()).isEqualTo("alice");
                    assertThat(entity.getStatus())
                            .isEqualTo(HumanConfirmationStatus.PENDING.name());
                    assertThat(entity.getVersion()).isEqualTo(1);
                    assertThat(entity.getOptionsJson())
                            .isEqualTo("[\"CONFIRM\",\"REMOVE\"]");
                    assertThat(entity.getAnswerJson()).isNull();
                    assertThat(entity.getClaimTextSha256())
                            .isEqualTo(AgentToolHashing.sha256(
                                    entity.getClaimText()
                            ));
                    assertThat(entity.getCreateTime()).isEqualTo(now);
                });
        assertThat(captor.getAllValues())
                .extracting(HumanConfirmationEntity::getClaimId)
                .containsExactly(
                        "claim_" + "a".repeat(64),
                        "claim_" + "b".repeat(64)
                );
    }

    @Test
    void shouldRejectPassedReportOrDuplicateConfirmationSet() {
        assertThatIllegalStateException().isThrownBy(() ->
                service.createPending(
                        run(),
                        step(),
                        artifact(),
                        report(true),
                        LocalDateTime.now()
                ));

        when(mapper.findByRunAndStep(301L, 407L))
                .thenReturn(List.of(mock(HumanConfirmationEntity.class)));
        assertThatIllegalStateException().isThrownBy(() ->
                service.createPending(
                        run(),
                        step(),
                        artifact(),
                        report(false),
                        LocalDateTime.now()
                ));
    }

    @Test
    void shouldCancelOnlyPendingRowsThroughConditionalMapper() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 30, 6, 0);

        service.cancelPending(301L, now);

        verify(mapper).cancelPendingByRun(301L, now);
    }

    @Test
    void shouldBuildToolInputOnlyFromAnsweredCanonicalRows() {
        HumanConfirmationEntity answered = answeredConfirmation();
        when(mapper.findByRunAndStep(301L, 407L))
                .thenReturn(List.of(answered));

        var confirmations = service.answeredConfirmations(run(), step());

        assertThat(confirmations).singleElement().satisfies(item -> {
            assertThat(item.confirmationId()).isEqualTo(501L);
            assertThat(item.version()).isEqualTo(2);
            assertThat(item.claimId()).isEqualTo(answered.getClaimId());
            assertThat(item.decision())
                    .isEqualTo(
                            EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
                    );
            assertThat(item.attestedText())
                    .isEqualTo(answered.getClaimText());
            assertThat(item.attestedTextSha256())
                    .isEqualTo(answered.getClaimTextSha256());
        });
    }

    @Test
    void tamperedAnswerPayloadMustFailClosedBeforeToolExecution() {
        HumanConfirmationEntity answered = answeredConfirmation();
        answered.setAnswerJson(codec.writeAnswer(
                new HumanConfirmationAnswerPayload(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                        answered.getClaimId(),
                        "被篡改的事实",
                        AgentToolHashing.sha256("被篡改的事实")
                )
        ));
        when(mapper.findByRunAndStep(301L, 407L))
                .thenReturn(List.of(answered));

        assertThatIllegalStateException().isThrownBy(() ->
                service.answeredConfirmations(run(), step())
        ).withMessageContaining("冻结 Claim 不一致");
    }

    @Test
    void persistedServerAnswerMustDriveSecondFactCheckWithoutRawBrowserText() {
        String resumeVersion = "rv_" + "c".repeat(64);
        String jdVersion = "jdv_" + "d".repeat(64);
        var evidenceSet = new ResumeEvidenceModels.EvidenceSet(
                7L,
                resumeVersion,
                "e".repeat(64),
                List.of(new ResumeEvidenceModels.Evidence(
                        "ev_" + "f".repeat(64),
                        ResumeEvidenceModels.EvidenceType.PROJECT,
                        "项目",
                        "负责 Java 服务开发",
                        AgentToolHashing.sha256("负责 Java 服务开发"),
                        0,
                        12,
                        1,
                        1,
                        null,
                        List.of("java"),
                        List.of()
                ))
        );
        var draft = new ResumeDraftModels.Draft(
                "使用 Kafka 构建消息链路",
                List.of(),
                List.of(),
                "LOCAL_DEMO",
                70,
                resumeVersion,
                jdVersion
        );
        var tool = new EvidenceFactCheckerTool();
        var context = new AgentToolContext(301L, 407L, "alice", 7L);
        var first = tool.execute(
                context,
                new EvidenceFactCheckModels.Input(
                        101L,
                        102L,
                        103L,
                        70,
                        evidenceSet,
                        draft,
                        List.of()
                )
        );
        HumanConfirmationEntity answered = answeredConfirmation();
        answered.setClaimId(first.claimReviews().get(0).claimId());
        answered.setClaimText(first.claimReviews().get(0).text());
        answered.setClaimTextSha256(
                AgentToolHashing.sha256(answered.getClaimText())
        );
        answered.setAnswerJson(codec.writeAnswer(
                new HumanConfirmationAnswerPayload(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                        answered.getClaimId(),
                        answered.getClaimText(),
                        answered.getClaimTextSha256()
                )
        ));
        when(mapper.findByRunAndStep(301L, 407L))
                .thenReturn(List.of(answered));

        var second = tool.execute(
                context,
                new EvidenceFactCheckModels.Input(
                        101L,
                        102L,
                        103L,
                        70,
                        evidenceSet,
                        draft,
                        service.answeredConfirmations(run(), step())
                )
        );

        assertThat(first.passed()).isFalse();
        assertThat(second.passed()).isTrue();
        assertThat(second.claimReviews()).singleElement().satisfies(review -> {
            assertThat(review.verdict())
                    .isEqualTo(
                            EvidenceFactCheckModels.ClaimVerdict.USER_CONFIRMED
                    );
            assertThat(review.confirmationId()).isEqualTo(501L);
            assertThat(review.confirmationVersion()).isEqualTo(2);
            assertThat(review.evidenceIds()).isEmpty();
        });
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setOwnerUsername("alice");
        run.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        return run;
    }

    private AgentStepEntity step() {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(407L);
        step.setRunId(301L);
        step.setStepType(AgentStepType.FACT_CHECK.name());
        return step;
    }

    private AgentArtifactEntity artifact() {
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setId(701L);
        artifact.setRunId(301L);
        artifact.setProducerStepId(407L);
        return artifact;
    }

    private HumanConfirmationEntity answeredConfirmation() {
        LocalDateTime answeredAt = LocalDateTime.of(2026, 7, 30, 9, 0);
        String text = "使用 Kafka";
        String claimId = "claim_" + "a".repeat(64);
        HumanConfirmationEntity entity = new HumanConfirmationEntity();
        entity.setId(501L);
        entity.setRunId(301L);
        entity.setStepId(407L);
        entity.setAssessmentArtifactId(701L);
        entity.setOwnerUsername("alice");
        entity.setClaimId(claimId);
        entity.setClaimText(text);
        entity.setClaimTextSha256(AgentToolHashing.sha256(text));
        entity.setStatus(HumanConfirmationStatus.ANSWERED.name());
        entity.setVersion(2);
        entity.setAnsweredBy("alice");
        entity.setAnsweredTime(answeredAt);
        entity.setAnswerJson(codec.writeAnswer(
                new HumanConfirmationAnswerPayload(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                        claimId,
                        text,
                        AgentToolHashing.sha256(text)
                )
        ));
        return entity;
    }

    private EvidenceFactCheckModels.Report report(boolean passed) {
        return new EvidenceFactCheckModels.Report(
                passed,
                List.of(
                        review(
                                "claim_" + "a".repeat(64),
                                EvidenceFactCheckModels.ClaimType.SUMMARY,
                                0,
                                "使用 Kafka"
                        ),
                        review(
                                "claim_" + "b".repeat(64),
                                EvidenceFactCheckModels.ClaimType.HIGHLIGHT,
                                0,
                                "达到 1000 QPS"
                        )
                ),
                new EvidenceFactCheckModels.SafeDraft(
                        "存在尚未确认的候选事实，当前版本未发布无证据改写。",
                        List.of(),
                        List.of(),
                        "FACT_GATED/DEEPSEEK",
                        70,
                        "rv_" + "c".repeat(64),
                        "jdv_" + "d".repeat(64)
                ),
                List.of("singleEvidenceCoverage"),
                "等待确认"
        );
    }

    private EvidenceFactCheckModels.ClaimReview review(
            String claimId,
            EvidenceFactCheckModels.ClaimType type,
            int index,
            String text
    ) {
        return new EvidenceFactCheckModels.ClaimReview(
                claimId,
                type,
                index,
                text,
                EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION,
                List.of(),
                null,
                null,
                "NO_SINGLE_EVIDENCE_COVERS_CLAIM"
        );
    }
}
