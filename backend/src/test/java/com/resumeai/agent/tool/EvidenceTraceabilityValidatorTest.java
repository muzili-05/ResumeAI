package com.resumeai.agent.tool;

import com.resumeai.agent.tool.impl.GapAnalyzerTool;
import com.resumeai.agent.tool.impl.JdAnalyzerTool;
import com.resumeai.agent.tool.impl.ResumeEvidenceExtractorTool;
import com.resumeai.agent.tool.model.GapAnalysisModels;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentToolHashing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/** JSON Schema 无法表达的 A2 跨产物、原文位置和稳定 ID 负向门禁。 */
class EvidenceTraceabilityValidatorTest {
    private static final AgentToolContext CONTEXT =
            new AgentToolContext(901L, 902L, "traceability-user", 903L);

    private EvidenceTraceabilityValidator validator;
    private JdAnalyzerTool jdAnalyzer;
    private ResumeEvidenceExtractorTool evidenceExtractor;
    private GapAnalyzerTool gapAnalyzer;

    @BeforeEach
    void setUp() {
        validator = new EvidenceTraceabilityValidator();
        jdAnalyzer = new JdAnalyzerTool(validator);
        evidenceExtractor = new ResumeEvidenceExtractorTool(validator);
        gapAnalyzer = new GapAnalyzerTool(validator);
    }

    @Test
    void shouldRejectDanglingEvidenceReference() {
        Fixture fixture = fixture("要求掌握 Java", "技能：Java");
        GapAnalysisModels.Finding original =
                fixture.report().findings().get(0);
        GapAnalysisModels.Finding dangling = new GapAnalysisModels.Finding(
                original.requirementId(),
                original.requirementText(),
                original.status(),
                original.action(),
                List.of("ev_" + "f".repeat(64)),
                original.matchedTerms(),
                original.missingTerms(),
                original.reason(),
                original.confirmationQuestion()
        );

        assertThatIllegalStateException()
                .isThrownBy(() -> validator.validateGapReport(
                        fixture.profile(),
                        fixture.evidenceSet(),
                        withFinding(fixture.report(), dangling)
                ))
                .withMessageContaining("引用未知证据");
    }

    @Test
    void shouldRejectMatchedFindingWithoutEvidence() {
        Fixture fixture = fixture("要求掌握 Java", "技能：Java");
        GapAnalysisModels.Finding original =
                fixture.report().findings().get(0);
        GapAnalysisModels.Finding unsupportedMatch =
                new GapAnalysisModels.Finding(
                        original.requirementId(),
                        original.requirementText(),
                        GapAnalysisModels.EvidenceStatus.MATCHED,
                        GapAnalysisModels.FollowUpAction.NONE,
                        List.of(),
                        List.of(),
                        List.of(),
                        "试图在没有证据时标记已匹配",
                        null
                );

        assertThatIllegalStateException()
                .isThrownBy(() -> validator.validateGapReport(
                        fixture.profile(),
                        fixture.evidenceSet(),
                        withFinding(fixture.report(), unsupportedMatch)
                ))
                .withMessageContaining("MATCHED 必须引用证据");
    }

    @Test
    void shouldRejectEvidenceWhoseOffsetDoesNotPointToSourceText() {
        Fixture fixture = fixture("要求掌握 Java", "技能：Java");
        ResumeEvidenceModels.Evidence original =
                fixture.evidenceSet().evidence().get(0);
        ResumeEvidenceModels.Evidence wrongOffset =
                copyEvidence(
                        original,
                        original.evidenceId(),
                        original.sourceStart() + 1,
                        original.sourceEnd()
                );
        ResumeEvidenceModels.EvidenceSet changed =
                new ResumeEvidenceModels.EvidenceSet(
                        fixture.evidenceSet().resumeId(),
                        fixture.evidenceSet().resumeContentVersion(),
                        fixture.evidenceSet().sourceSha256(),
                        List.of(wrongOffset)
                );

        assertThatIllegalStateException()
                .isThrownBy(() -> validator.validateEvidenceSet(
                        fixture.evidenceInput(),
                        changed
                ))
                .withMessageContaining("简历证据与原文位置不一致");
    }

    @Test
    void shouldRejectEvidenceIdThatWasNotDerivedByStableServerRule() {
        Fixture fixture = fixture("要求掌握 Java", "技能：Java");
        ResumeEvidenceModels.Evidence original =
                fixture.evidenceSet().evidence().get(0);
        ResumeEvidenceModels.Evidence unstableId =
                copyEvidence(
                        original,
                        "ev_" + "0".repeat(64),
                        original.sourceStart(),
                        original.sourceEnd()
                );
        ResumeEvidenceModels.EvidenceSet changed =
                new ResumeEvidenceModels.EvidenceSet(
                        fixture.evidenceSet().resumeId(),
                        fixture.evidenceSet().resumeContentVersion(),
                        fixture.evidenceSet().sourceSha256(),
                        List.of(unstableId)
                );

        assertThatIllegalStateException()
                .isThrownBy(() -> validator.validateEvidenceSet(
                        fixture.evidenceInput(),
                        changed
                ))
                .withMessageContaining("evidenceId 不是服务端稳定标识");
    }

    @Test
    void shouldMatchOnlyTechnicalStackAndIgnoreSoftRequirements() {
        Fixture mixed = fixture(
                "要求掌握 Java\n抗压能力强\n具备良好沟通能力\n责任心强",
                "技能：Java"
        );

        assertThat(mixed.report().score()).isEqualTo(100);
        assertThat(mixed.report().totalRequirements()).isEqualTo(1);
        assertThat(mixed.report().findings())
                .extracting(GapAnalysisModels.Finding::requirementText)
                .containsExactly("要求掌握 Java");

        Fixture softOnly = fixture("抗压能力强\n具备良好沟通能力", "技能：Java");
        assertThat(softOnly.report().score()).isZero();
        assertThat(softOnly.report().findings()).isEmpty();
    }

    private Fixture fixture(String jd, String resume) {
        JdAnalysisModels.Input jdInput = new JdAnalysisModels.Input(
                jd,
                "jdv_" + AgentToolHashing.sha256(jd)
        );
        ResumeEvidenceModels.Input evidenceInput =
                new ResumeEvidenceModels.Input(
                        CONTEXT.resumeId(),
                        "rv_" + AgentToolHashing.sha256(resume),
                        AgentToolHashing.sha256(resume),
                        resume
                );
        JdAnalysisModels.Profile profile = jdAnalyzer.execute(CONTEXT, jdInput);
        ResumeEvidenceModels.EvidenceSet evidenceSet =
                evidenceExtractor.execute(CONTEXT, evidenceInput);
        GapAnalysisModels.GapReport report = gapAnalyzer.execute(
                CONTEXT,
                new GapAnalysisModels.Input(
                        1001L,
                        1002L,
                        profile,
                        evidenceSet
                )
        );
        return new Fixture(evidenceInput, profile, evidenceSet, report);
    }

    private GapAnalysisModels.GapReport withFinding(
            GapAnalysisModels.GapReport original,
            GapAnalysisModels.Finding finding
    ) {
        int matched = finding.status() == GapAnalysisModels.EvidenceStatus.MATCHED
                ? 1 : 0;
        int partial = finding.status() == GapAnalysisModels.EvidenceStatus.PARTIAL
                ? 1 : 0;
        int unknown = finding.status() == GapAnalysisModels.EvidenceStatus.UNKNOWN
                ? 1 : 0;
        return new GapAnalysisModels.GapReport(
                original.jdProfileArtifactId(),
                original.evidenceArtifactId(),
                original.jdContentVersion(),
                original.resumeContentVersion(),
                original.score(),
                1,
                matched,
                partial,
                unknown,
                List.of(finding)
        );
    }

    private ResumeEvidenceModels.Evidence copyEvidence(
            ResumeEvidenceModels.Evidence source,
            String evidenceId,
            int sourceStart,
            int sourceEnd
    ) {
        return new ResumeEvidenceModels.Evidence(
                evidenceId,
                source.evidenceType(),
                source.sectionName(),
                source.sourceText(),
                source.sourceTextSha256(),
                sourceStart,
                sourceEnd,
                source.lineStart(),
                source.lineEnd(),
                source.sourcePage(),
                source.normalizedTerms(),
                source.numbers()
        );
    }

    private record Fixture(
            ResumeEvidenceModels.Input evidenceInput,
            JdAnalysisModels.Profile profile,
            ResumeEvidenceModels.EvidenceSet evidenceSet,
            GapAnalysisModels.GapReport report
    ) {
    }
}
