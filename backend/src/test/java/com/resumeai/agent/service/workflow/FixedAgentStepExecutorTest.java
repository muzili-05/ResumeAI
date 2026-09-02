package com.resumeai.agent.service.workflow;

import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.artifact.AgentArtifactReader;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.service.planning.ControlledAgentPlanningService;
import com.resumeai.agent.tool.AuditedAgentToolRunner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentJsonSchemaValidator;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolRunner;
import com.resumeai.agent.tool.EvidenceTraceabilityValidator;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.agent.tool.impl.GapAnalyzerTool;
import com.resumeai.agent.tool.impl.JdAnalyzerTool;
import com.resumeai.agent.tool.impl.EvidenceFactCheckerTool;
import com.resumeai.agent.tool.impl.FactGatedReportAssemblerTool;
import com.resumeai.agent.tool.impl.ReportAssemblerTool;
import com.resumeai.agent.tool.impl.ResumeDraftGeneratorTool;
import com.resumeai.agent.tool.impl.ResumeEvidenceExtractorTool;
import com.resumeai.agent.tool.impl.StructureFactCheckerTool;
import com.resumeai.agent.tool.model.GapAnalysisModels;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeAnalysisService;
import com.resumeai.resume.service.ResumeService;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A1 可靠步骤边界与 A2 强类型工具链的联合回归测试。
 *
 * <p>测试通过真实 Schema 校验器和三个本地工具生成 Step 2～4，再把结果模拟成已经
 * 提交的不可变 Artifact，确保后续步骤只能沿 Step.outputArtifactId 读取可信产物。</p>
 */
class FixedAgentStepExecutorTest {
    private static final ValidatorFactory VALIDATOR_FACTORY =
            Validation.buildDefaultValidatorFactory();
    private static final LocalDateTime RESUME_VERSION =
            LocalDateTime.of(2026, 7, 28, 10, 0, 0);
    private static final String FULL_JD =
            "要求掌握 Java、Spring Boot、Redis 和 RabbitMQ 高并发开发";
    private static final String FULL_RESUME =
            "项目经历：使用 Java、Spring Boot、Redis 和 RabbitMQ 开发订单系统";

    private AgentStepMapper stepMapper;
    private AgentArtifactMapper artifactMapper;
    private AgentArtifactCodec artifactCodec;
    private AgentRunInputService runInputService;
    private ContentVersionFactory contentVersionFactory;
    private ResumeService resumeService;
    private ResumeAnalysisService analysisService;
    private ObjectMapper objectMapper;
    private FixedAgentStepExecutor executor;

    @BeforeEach
    void setUp() {
        stepMapper = mock(AgentStepMapper.class);
        artifactMapper = mock(AgentArtifactMapper.class);
        runInputService = mock(AgentRunInputService.class);
        resumeService = mock(ResumeService.class);
        analysisService = mock(ResumeAnalysisService.class);
        contentVersionFactory = new ContentVersionFactory();
        objectMapper = new ObjectMapper().findAndRegisterModules();
        artifactCodec = new AgentArtifactCodec(objectMapper);

        EvidenceTraceabilityValidator traceability =
                new EvidenceTraceabilityValidator();
        AgentJsonSchemaValidator schemaValidator =
                new AgentJsonSchemaValidator(objectMapper);
        AgentToolRunner toolRunner = new AgentToolRunner(
                VALIDATOR_FACTORY.getValidator(),
                schemaValidator,
                artifactCodec
        );
        JdAnalyzerTool jdAnalyzer = new JdAnalyzerTool(traceability);
        ResumeEvidenceExtractorTool evidenceExtractor =
                new ResumeEvidenceExtractorTool(traceability);
        GapAnalyzerTool gapAnalyzer = new GapAnalyzerTool(traceability);
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        );
        executor = new FixedAgentStepExecutor(
                new FixedAgentWorkflowDefinition(properties),
                new AgentArtifactReader(stepMapper, artifactMapper, artifactCodec),
                runInputService,
                contentVersionFactory,
                resumeService,
                analysisService,
                toolRunner,
                schemaValidator,
                traceability,
                jdAnalyzer,
                evidenceExtractor,
                gapAnalyzer,
                mock(ResumeDraftGeneratorTool.class),
                mock(StructureFactCheckerTool.class),
                mock(ReportAssemblerTool.class),
                mock(EvidenceFactCheckerTool.class),
                mock(FactGatedReportAssemblerTool.class),
                mock(ControlledAgentPlanningService.class),
                mock(AuditedAgentToolRunner.class),
                mock(HumanConfirmationPersistenceService.class),
                objectMapper
        );

        when(runInputService.require(301L)).thenReturn(runInput());
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(parsedResume(FULL_RESUME)));
    }

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    @Test
    void validateGoalShouldUseFrozenContentVersionsWithoutExposingRawJd() {
        AgentStepOutput output = execute(1);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.GOAL_VALIDATION);
        assertThat(output.outputSummary())
                .isEqualTo("目标与不可变内容版本校验通过")
                .doesNotContain(FULL_JD);
        JsonNode artifact = json(output.artifactContent());
        assertThat(artifact.get("valid").asBoolean()).isTrue();
        assertThat(artifact.get("resumeContentVersion").asText())
                .startsWith("rv_");
        assertThat(artifact.get("jdContentVersion").asText())
                .startsWith("jdv_");
        assertThat(artifact.get("resumeTextSha256").asText()).hasSize(64);
        assertThat(artifact.get("jdTextSha256").asText()).hasSize(64);
        assertThat(artifact.toString()).doesNotContain(FULL_JD);
        verifyNoInteractions(resumeService, analysisService, artifactMapper);
    }

    @Test
    void validateGoalShouldRejectJdThatDiffersFromFrozenRunInput() {
        AgentRunInputEntity corrupted = runInput();
        corrupted.setJdContentVersion("jdv_" + "0".repeat(64));
        when(runInputService.require(301L)).thenReturn(corrupted);

        assertThatIllegalStateException()
                .isThrownBy(() -> execute(1))
                .withMessageContaining("JD 内容版本");
    }

    @Test
    void analyzeJdShouldReturnValidatedVersionedToolEnvelope() {
        AgentStepOutput output = execute(2);
        ToolArtifactEnvelope<JdAnalysisModels.Profile> envelope =
                envelope(output, JdAnalysisModels.Profile.class);

        assertThat(output.artifactType()).isEqualTo(AgentArtifactType.JD_PROFILE);
        assertContract(envelope, AgentToolContracts.JD_ANALYZER);
        assertThat(envelope.inputArtifactIds()).isEmpty();
        assertThat(envelope.data().requirements()).isNotEmpty();
        envelope.data().requirements().forEach(requirement ->
                assertThat(FULL_JD.substring(
                        requirement.sourceStart(),
                        requirement.sourceEnd()
                )).isEqualTo(requirement.text())
        );
        assertThat(output.outputSummary())
                .contains("可追溯岗位要求")
                .doesNotContain(FULL_JD);
        verifyNoInteractions(resumeService, analysisService, artifactMapper);
    }

    @Test
    void extractEvidenceShouldReturnValidatedEnvelopeAndStableAnchors() {
        commit(1, execute(1));

        AgentStepOutput output = execute(3);
        ToolArtifactEnvelope<ResumeEvidenceModels.EvidenceSet> envelope =
                envelope(output, ResumeEvidenceModels.EvidenceSet.class);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT);
        assertContract(
                envelope,
                AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR
        );
        assertThat(envelope.inputArtifactIds()).containsExactly(501L);
        assertThat(output.evidenceAnchors())
                .containsExactlyElementsOf(envelope.data().evidence());
        assertThat(envelope.data().evidence()).isNotEmpty();
        envelope.data().evidence().forEach(evidence -> {
            assertThat(FULL_RESUME.substring(
                    evidence.sourceStart(),
                    evidence.sourceEnd()
            )).isEqualTo(evidence.sourceText());
            assertThat(evidence.evidenceId()).matches("ev_[0-9a-f]{64}");
        });
        assertThat(output.outputSummary()).doesNotContain(FULL_RESUME);
        verify(analysisService, never()).optimize(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void analyzeGapShouldUseOnlyCommittedJdAndEvidenceArtifacts() {
        prepareEvidenceArtifacts();

        AgentStepOutput output = execute(4);
        ToolArtifactEnvelope<GapAnalysisModels.GapReport> envelope =
                envelope(output, GapAnalysisModels.GapReport.class);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.GAP_ANALYSIS);
        assertContract(envelope, AgentToolContracts.GAP_ANALYZER);
        assertThat(envelope.inputArtifactIds()).containsExactly(502L, 503L);
        assertThat(envelope.data().findings())
                .hasSize(envelope.data().totalRequirements());
        assertThat(envelope.data().findings())
                .extracting(GapAnalysisModels.Finding::requirementId)
                .doesNotHaveDuplicates();
        SetAssertions.assertReferencesExist(
                envelope.data(),
                committedEvidenceSet()
        );
        assertThat(output.outputSummary())
                .contains("匹配")
                .contains("部分")
                .contains("未知");
        verify(analysisService, never()).optimize(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void rewriteResumeShouldCallExistingAnalysisOnlyAtStepFive() {
        GapAnalysisModels.GapReport gap = prepareGapArtifact();
        AnalysisModels.ResumeOptimization candidate = optimization();
        when(analysisService.optimize(7L, FULL_JD, "alice"))
                .thenReturn(candidate);

        AgentStepOutput output = execute(5);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.REWRITE_DRAFT);
        JsonNode draft = json(output.artifactContent());
        assertThat(draft.get("optimizedSummary").asText())
                .isEqualTo(candidate.optimizedSummary());
        assertThat(draft.get("rewrittenHighlights").get(0).asText())
                .isEqualTo("项目亮点");
        assertThat(draft.get("source").asText()).isEqualTo("LOCAL_DEMO");
        assertThat(draft.get("evidenceScore").asInt()).isEqualTo(gap.score());
        assertThat(output.outputSummary()).contains("A4");
        verify(analysisService).optimize(7L, FULL_JD, "alice");
    }

    @Test
    void rewriteResumeShouldRejectNullAnalysisResult() {
        prepareGapArtifact();
        when(analysisService.optimize(7L, FULL_JD, "alice")).thenReturn(null);

        assertBusinessError(() -> execute(5), ErrorCode.UPSTREAM_SERVICE_ERROR);
    }

    @Test
    void factCheckShouldValidateA2EvidenceChainAndDeclareA4Boundary() {
        prepareDraftArtifact();

        AgentStepOutput output = execute(6);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.FACT_CHECK_REPORT);
        JsonNode report = json(output.artifactContent());
        assertThat(report.get("passed").asBoolean()).isTrue();
        assertThat(report.get("checks"))
                .extracting(JsonNode::asText)
                .contains("gapEvidenceTraceability");
        assertThat(report.get("scopeNote").asText())
                .contains("A2")
                .contains("A4")
                .contains("尚未校验候选改写");
        assertThat(output.outputSummary())
                .contains("证据链")
                .contains("A4");
    }

    @Test
    void generateReportShouldProjectEvidenceGapIntoCompatibleAiJobResult() {
        GapAnalysisModels.GapReport gap = prepareDraftArtifact();
        commit(6, execute(6));

        AgentStepOutput output = execute(7);

        assertThat(output.artifactType())
                .isEqualTo(AgentArtifactType.FINAL_REPORT);
        assertThat(output.finalResult()).isNotNull();
        assertThat(output.finalResult().score()).isEqualTo(gap.score());
        assertThat(output.finalResult().optimizedSummary())
                .isEqualTo("优化摘要");
        assertThat(output.finalResult().rewrittenHighlights())
                .containsExactly("项目亮点");
        assertThat(output.finalResult().source()).isEqualTo("LOCAL_DEMO");
        assertThat(output.finalResult().matchedSkills())
                .hasSize(gap.matchedCount());
        assertThat(output.finalResult().missingSkills())
                .hasSize(gap.partialCount() + gap.unknownCount());
        assertThat(output.outputSummary()).contains("保守标记");
    }

    @Test
    void generateReportShouldRejectFailedStructuralAndEvidenceGate() {
        prepareDraftArtifact();
        commit(
                6,
                AgentStepOutput.checkpoint(
                        AgentArtifactType.FACT_CHECK_REPORT,
                        Map.of(
                                "passed", false,
                                "checks", List.of(),
                                "scopeNote", "failed"
                        ),
                        "门禁失败"
                )
        );

        assertThatIllegalStateException()
                .isThrownBy(() -> execute(7))
                .withMessageContaining("证据链检查未通过");
    }

    @Test
    void shouldRejectPersistedStepTypeThatDoesNotMatchFixedStepNumber() {
        AgentStepEntity corrupted = step(1);
        corrupted.setStepType(AgentStepType.ANALYZE_JD.name());

        assertThatIllegalStateException()
                .isThrownBy(() -> executor.execute(job(), run(), corrupted))
                .withMessageContaining("步骤协议不一致");

        verifyNoInteractions(
                artifactMapper,
                resumeService,
                analysisService,
                runInputService
        );
    }

    @Test
    void shouldFailWhenRequiredCommittedArtifactIsMissing() {
        assertThatIllegalStateException()
                .isThrownBy(() -> execute(5))
                .withMessageContaining("缺少已提交的前置步骤产物")
                .withMessageContaining("stepType=ANALYZE_GAP");
    }

    @Test
    void shouldFailWhenCommittedArtifactHashWasTampered() {
        AgentArtifactEntity gapArtifact = prepareGapArtifactEntity();
        gapArtifact.setContentJson("{\"tampered\":true}");

        assertThatThrownBy(() -> execute(5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("完整性校验失败");
    }

    @Test
    void extractEvidenceShouldRejectResumeBodyChangedAfterRunCreation() {
        when(resumeService.findById(7L, "alice")).thenReturn(
                Optional.of(parsedResume(FULL_RESUME + "，新增未冻结内容"))
        );

        assertBusinessError(() -> execute(3), ErrorCode.RESOURCE_STATE_CONFLICT);
    }

    @Test
    void extractEvidenceShouldRejectResumeThatIsNotParsed() {
        ResumeDetail parsing = new ResumeDetail(
                7L,
                "resume.pdf",
                "stored.pdf",
                null,
                null,
                ResumeStatus.PROCESSING,
                null,
                RESUME_VERSION,
                RESUME_VERSION
        );
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(parsing));

        assertBusinessError(() -> execute(3), ErrorCode.RESOURCE_STATE_CONFLICT);
    }

    private void prepareEvidenceArtifacts() {
        commit(1, execute(1));
        commit(2, execute(2));
        commit(3, execute(3));
    }

    private GapAnalysisModels.GapReport prepareGapArtifact() {
        prepareEvidenceArtifacts();
        AgentStepOutput gapOutput = execute(4);
        commit(4, gapOutput);
        return envelope(gapOutput, GapAnalysisModels.GapReport.class).data();
    }

    private AgentArtifactEntity prepareGapArtifactEntity() {
        prepareEvidenceArtifacts();
        return commit(4, execute(4));
    }

    private GapAnalysisModels.GapReport prepareDraftArtifact() {
        GapAnalysisModels.GapReport gap = prepareGapArtifact();
        when(analysisService.optimize(7L, FULL_JD, "alice"))
                .thenReturn(optimization());
        commit(5, execute(5));
        return gap;
    }

    private ResumeEvidenceModels.EvidenceSet committedEvidenceSet() {
        AgentArtifactEntity artifact = artifactMapper.selectById(503L);
        JsonNode envelope = artifactCodec.readVerified(artifact);
        return objectMapper.convertValue(
                envelope.get("data"),
                ResumeEvidenceModels.EvidenceSet.class
        );
    }

    private AgentArtifactEntity commit(int stepNo, AgentStepOutput output) {
        long artifactId = 500L + stepNo;
        AgentStepEntity committedStep = step(stepNo);
        committedStep.setStatus(AgentStepStatus.SUCCEEDED.name());
        committedStep.setOutputArtifactId(artifactId);
        when(stepMapper.findByRunAndStepNo(301L, stepNo))
                .thenReturn(committedStep);
        when(stepMapper.findByRunAndStepType(
                301L,
                committedStep.getStepType()
        )).thenReturn(committedStep);

        AgentArtifactCodec.EncodedArtifact encoded =
                artifactCodec.encode(output.artifactContent());
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setId(artifactId);
        artifact.setRunId(301L);
        artifact.setProducerStepId(committedStep.getId());
        artifact.setArtifactType(output.artifactType().name());
        artifact.setArtifactVersion(1);
        artifact.setContentJson(encoded.contentJson());
        artifact.setContentHash(encoded.contentHash());
        when(artifactMapper.selectById(artifactId)).thenReturn(artifact);
        return artifact;
    }

    @SuppressWarnings("unchecked")
    private <T> ToolArtifactEnvelope<T> envelope(
            AgentStepOutput output,
            Class<T> dataType
    ) {
        assertThat(output.artifactContent())
                .isInstanceOf(ToolArtifactEnvelope.class);
        ToolArtifactEnvelope<?> value =
                (ToolArtifactEnvelope<?>) output.artifactContent();
        assertThat(value.data()).isInstanceOf(dataType);
        return (ToolArtifactEnvelope<T>) value;
    }

    private void assertContract(
            ToolArtifactEnvelope<?> envelope,
            com.resumeai.agent.tool.AgentToolContract contract
    ) {
        assertThat(envelope.toolName()).isEqualTo(contract.toolName());
        assertThat(envelope.toolVersion()).isEqualTo(contract.toolVersion());
        assertThat(envelope.inputSchema()).isEqualTo(contract.inputSchema());
        assertThat(envelope.outputSchema()).isEqualTo(contract.outputSchema());
        assertThat(envelope.schemaVersion()).isEqualTo(contract.schemaVersion());
        assertThat(envelope.inputHash()).matches("[0-9a-f]{64}");
    }

    private AgentStepOutput execute(int stepNo) {
        return executor.execute(job(), run(), step(stepNo));
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setOwnerUsername("alice");
        job.setResumeId(7L);
        job.setJobDescription(FULL_JD);
        return job;
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setOwnerUsername("alice");
        run.setResumeId(7L);
        run.setResumeVersionTime(RESUME_VERSION);
        run.setGoalType("RESUME_OPTIMIZATION");
        run.setWorkflowVersion(AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION);
        return run;
    }

    private AgentStepEntity step(int stepNo) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(400L + stepNo);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(List.of(
                AgentStepType.VALIDATE_GOAL,
                AgentStepType.ANALYZE_JD,
                AgentStepType.EXTRACT_EVIDENCE,
                AgentStepType.ANALYZE_GAP,
                AgentStepType.REWRITE_RESUME,
                AgentStepType.FACT_CHECK,
                AgentStepType.GENERATE_REPORT
        ).get(stepNo - 1).name());
        return step;
    }

    private AgentRunInputEntity runInput() {
        var resumeVersion = contentVersionFactory.resume(FULL_RESUME);
        var jdVersion = contentVersionFactory.jobDescription(FULL_JD);
        AgentRunInputEntity input = new AgentRunInputEntity();
        input.setRunId(301L);
        input.setResumeContentVersion(resumeVersion.value());
        input.setResumeTextSha256(resumeVersion.textSha256());
        input.setJdContentVersion(jdVersion.value());
        input.setJdTextSha256(jdVersion.textSha256());
        input.setExtractionVersion("pdfbox-flat-v1");
        return input;
    }

    private ResumeDetail parsedResume(String text) {
        return new ResumeDetail(
                7L,
                "resume.pdf",
                "stored.pdf",
                text,
                "{\"skills\":[\"Java\",\"Redis\"]}",
                ResumeStatus.PARSED,
                null,
                RESUME_VERSION.minusHours(1),
                RESUME_VERSION
        );
    }

    private AnalysisModels.ResumeOptimization optimization() {
        return new AnalysisModels.ResumeOptimization(
                88,
                List.of("Java"),
                List.of("Redis"),
                "优化摘要",
                List.of("项目亮点"),
                List.of("补充真实指标"),
                "LOCAL_DEMO"
        );
    }

    private JsonNode json(Object value) {
        return objectMapper.valueToTree(value);
    }

    private void assertBusinessError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(expected)
                );
    }

    /**
     * 把集合交叉引用断言从主流程中收拢，避免测试主体重复实现生产算法。
     */
    private static final class SetAssertions {
        private SetAssertions() {
        }

        static void assertReferencesExist(
                GapAnalysisModels.GapReport report,
                ResumeEvidenceModels.EvidenceSet evidenceSet
        ) {
            var available = new HashSet<>(
                    evidenceSet.evidence().stream()
                            .map(ResumeEvidenceModels.Evidence::evidenceId)
                            .toList()
            );
            report.findings().forEach(finding ->
                    assertThat(available).containsAll(finding.evidenceIds())
            );
        }
    }
}
