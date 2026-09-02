package com.resumeai.agent.service.runtime.checkpoint;

import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.evidence.ResumeEvidenceEntity;
import com.resumeai.agent.service.evidence.ResumeEvidenceService;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentToolHashing;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.analysisclient.AnalysisModels;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 检查点事务的令牌、游标与最终结果条件测试。
 *
 * <p>测试关注“只有持有当前执行令牌并命中预期游标的线程才能推进”，这是重启恢复时
 * 防止旧线程迟到覆盖新结果的核心。</p>
 */
class AgentCheckpointServiceTest {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";

    private AgentRunMapper runMapper;
    private AgentStepMapper stepMapper;
    private AgentArtifactMapper artifactMapper;
    private AiJobMapper aiJobMapper;
    private AgentArtifactCodec artifactCodec;
    private ObjectMapper objectMapper;
    private AgentRunInputService runInputService;
    private ResumeEvidenceService resumeEvidenceService;
    private AgentCheckpointService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        artifactMapper = mock(AgentArtifactMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        artifactCodec = mock(AgentArtifactCodec.class);
        runInputService = mock(AgentRunInputService.class);
        resumeEvidenceService = mock(ResumeEvidenceService.class);
        when(stepMapper.currentDatabaseTime())
                .thenReturn(LocalDateTime.now());
        objectMapper = new ObjectMapper().findAndRegisterModules();
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        );
        service = new AgentCheckpointService(
                runMapper,
                stepMapper,
                artifactMapper,
                aiJobMapper,
                new FixedAgentWorkflowDefinition(properties),
                artifactCodec,
                objectMapper,
                runInputService,
                resumeEvidenceService,
                mock(AgentPlanningPersistenceService.class),
                mock(AgentToolCallPersistenceService.class),
                mock(AgentRunPolicyMapper.class),
                mock(AgentStepPolicyMapper.class),
                properties,
                mock(HumanConfirmationPersistenceService.class)
        );
    }

    @Test
    void shouldAtomicallyAdvanceANonFinalCheckpointAndRefreshOuterJobHeartbeat() {
        AiJobEntity job = job();
        AgentRunEntity run = run(0, AgentRunStatus.RUNNING);
        AgentStepEntity step = step(1, AgentStepType.VALIDATE_GOAL);
        stubArtifactInsert();
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.markSucceeded(
                eq(401L), eq("token-1"), eq("目标有效"), eq(501L), eq(12L), any()
        )).thenReturn(1);
        when(runMapper.advanceCheckpoint(eq(301L), eq(0), eq(1), any())).thenReturn(1);
        when(aiJobMapper.touchRunning(
                eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(1);

        service.complete(
                job,
                run,
                step,
                "token-1",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.GOAL_VALIDATION,
                        Map.of("valid", true),
                        "目标有效"
                ),
                12,
                20
        );

        ArgumentCaptor<AgentArtifactEntity> artifactCaptor =
                ArgumentCaptor.forClass(AgentArtifactEntity.class);
        verify(artifactMapper).insert(artifactCaptor.capture());
        assertThat(artifactCaptor.getValue()).satisfies(artifact -> {
            assertThat(artifact.getRunId()).isEqualTo(301L);
            assertThat(artifact.getProducerStepId()).isEqualTo(401L);
            assertThat(artifact.getArtifactType())
                    .isEqualTo(AgentArtifactType.GOAL_VALIDATION.name());
            assertThat(artifact.getArtifactVersion()).isEqualTo(1);
            assertThat(artifact.getContentJson()).isEqualTo("{\"valid\":true}");
            assertThat(artifact.getContentHash()).isEqualTo("hash");
        });
        verify(runMapper).advanceCheckpoint(eq(301L), eq(0), eq(1), any());
        verify(aiJobMapper).touchRunning(eq(88L), eq(JOB_TOKEN), any());
        verify(runMapper, never()).markSucceeded(any(), anyInt(), anyInt(), any(), any());
        verify(aiJobMapper, never()).markSucceeded(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldRejectAnArtifactTypeThatDoesNotBelongToTheStep() {
        assertThatIllegalStateException()
                .isThrownBy(() -> service.complete(
                        job(),
                        run(0, AgentRunStatus.RUNNING),
                        step(1, AgentStepType.VALIDATE_GOAL),
                        "token-1",
                        AgentStepOutput.checkpoint(
                                AgentArtifactType.JD_PROFILE,
                                Map.of(),
                                "错误产物"
                        ),
                        1,
                        1
                ))
                .withMessageContaining("产物类型");

        verifyNoInteractions(artifactMapper, artifactCodec);
    }

    @Test
    void shouldDiscardCompletionWhenRunCheckpointHasAlreadyMoved() {
        when(runMapper.findByIdForUpdate(301L))
                .thenReturn(run(1, AgentRunStatus.RUNNING));

        assertSuperseded(() -> service.complete(
                job(),
                run(0, AgentRunStatus.RUNNING),
                step(1, AgentStepType.VALIDATE_GOAL),
                "old-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.GOAL_VALIDATION,
                        Map.of("valid", true),
                        "目标有效"
                ),
                1,
                1
        ));

        verifyNoInteractions(artifactMapper, artifactCodec);
        verify(stepMapper, never()).markSucceeded(any(), any(), any(), any(), anyLong(), any());
    }

    @Test
    void shouldRollbackInsertedArtifactWhenExecutionTokenIsStale() {
        AgentRunEntity run = run(0, AgentRunStatus.RUNNING);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        stubArtifactInsert();
        when(stepMapper.markSucceeded(
                eq(401L), eq("old-token"), any(), eq(501L), anyLong(), any()
        )).thenReturn(0);

        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional = transactional(service, transactionManager);

        assertSuperseded(() -> transactional.complete(
                job(),
                run,
                step(1, AgentStepType.VALIDATE_GOAL),
                "old-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.GOAL_VALIDATION,
                        Map.of("valid", true),
                        "目标有效"
                ),
                1,
                1
        ));

        verify(transactionManager).rollback(transaction);
        verify(transactionManager, never()).commit(transaction);
        verify(runMapper, never()).advanceCheckpoint(any(), anyInt(), anyInt(), any());
        verify(aiJobMapper, never()).touchRunning(
                any(), anyString(), any()
        );
    }

    @Test
    void shouldDiscardCompletionWhenConditionalCheckpointAdvanceLosesTheRace() {
        AgentRunEntity run = run(0, AgentRunStatus.RUNNING);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        stubArtifactInsert();
        when(stepMapper.markSucceeded(
                eq(401L), eq("token-1"), any(), eq(501L), anyLong(), any()
        )).thenReturn(1);
        when(runMapper.advanceCheckpoint(eq(301L), eq(0), eq(1), any())).thenReturn(0);

        assertSuperseded(() -> service.complete(
                job(),
                run,
                step(1, AgentStepType.VALIDATE_GOAL),
                "token-1",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.GOAL_VALIDATION,
                        Map.of("valid", true),
                        "目标有效"
                ),
                1,
                1
        ));

        verify(aiJobMapper, never()).touchRunning(
                any(), anyString(), any()
        );
    }

    @Test
    void shouldPersistEvidenceAnchorsInsideSuccessfulCheckpointTransaction() {
        AgentRunEntity run = run(2, AgentRunStatus.RUNNING);
        run.setOwnerUsername("alice");
        run.setResumeId(7L);
        AgentStepEntity step = step(3, AgentStepType.EXTRACT_EVIDENCE);
        ResumeEvidenceModels.Evidence evidence = evidence();
        AgentRunInputEntity runInput = runInput();
        ResumeEvidenceEntity anchor = anchor(
                evidence.evidenceId(),
                evidence.sourceTextSha256()
        );

        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runInputService.require(301L)).thenReturn(runInput);
        when(resumeEvidenceService.createAnchor(
                eq("alice"),
                eq(7L),
                eq(runInput.getResumeContentVersion()),
                eq(evidence.sourceText()),
                eq(evidence.sourceStart()),
                eq(evidence.sourceEnd()),
                eq(evidence.lineStart()),
                eq(evidence.lineEnd()),
                eq(evidence.sourcePage()),
                any()
        )).thenReturn(anchor);
        when(resumeEvidenceService.persist(anchor)).thenReturn(anchor);
        stubArtifactInsert();
        when(stepMapper.markSucceeded(
                eq(403L), eq("token-3"), any(), eq(501L), eq(12L), any()
        )).thenReturn(1);
        when(runMapper.advanceCheckpoint(eq(301L), eq(2), eq(3), any()))
                .thenReturn(1);
        when(aiJobMapper.touchRunning(
                eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(1);

        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional =
                transactional(service, transactionManager);

        transactional.complete(
                job(),
                run,
                step,
                "token-3",
                AgentStepOutput.checkpointWithEvidence(
                        AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                        evidenceEnvelope(evidence),
                        "证据已提取",
                        List.of(evidence)
                ),
                12,
                20
        );

        verify(resumeEvidenceService).persist(anchor);
        verify(artifactMapper).insert(any(AgentArtifactEntity.class));
        verify(stepMapper).markSucceeded(
                eq(403L), eq("token-3"), any(), eq(501L), eq(12L), any()
        );
        verify(transactionManager).commit(transaction);
        verify(transactionManager, never()).rollback(transaction);
    }

    @Test
    void shouldRejectEvidenceWhenToolIdDoesNotMatchServerAnchor() {
        AgentRunEntity run = run(2, AgentRunStatus.RUNNING);
        run.setOwnerUsername("alice");
        run.setResumeId(7L);
        ResumeEvidenceModels.Evidence evidence = evidence();
        AgentRunInputEntity runInput = runInput();
        ResumeEvidenceEntity mismatched = anchor(
                "ev_" + "f".repeat(64),
                evidence.sourceTextSha256()
        );

        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runInputService.require(301L)).thenReturn(runInput);
        when(resumeEvidenceService.createAnchor(
                eq("alice"),
                eq(7L),
                eq(runInput.getResumeContentVersion()),
                eq(evidence.sourceText()),
                eq(evidence.sourceStart()),
                eq(evidence.sourceEnd()),
                eq(evidence.lineStart()),
                eq(evidence.lineEnd()),
                eq(evidence.sourcePage()),
                any()
        )).thenReturn(mismatched);

        assertThatIllegalStateException()
                .isThrownBy(() -> service.complete(
                        job(),
                        run,
                        step(3, AgentStepType.EXTRACT_EVIDENCE),
                        "token-3",
                        AgentStepOutput.checkpointWithEvidence(
                                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                                evidenceEnvelope(evidence),
                                "证据已提取",
                                List.of(evidence)
                        ),
                        1,
                        1
                ))
                .withMessageContaining("证据 ID")
                .withMessageContaining("不一致");

        verify(resumeEvidenceService, never()).persist(any());
        verifyNoInteractions(artifactMapper, artifactCodec);
        verify(stepMapper, never()).markSucceeded(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(runMapper, never()).advanceCheckpoint(
                any(), anyInt(), anyInt(), any()
        );
    }

    @Test
    void shouldCompleteFinalRunAndOuterJobWithTheSameFinalArtifact() {
        AiJobEntity job = job();
        AgentRunEntity run = run(6, AgentRunStatus.RUNNING);
        AgentStepEntity step = step(7, AgentStepType.GENERATE_REPORT);
        AnalysisModels.ResumeOptimization result = optimization();
        stubArtifactInsert();
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.markSucceeded(
                eq(407L), eq("token-7"), eq("报告完成"), eq(501L), eq(30L), any()
        )).thenReturn(1);
        when(runMapper.markSucceeded(
                eq(301L), eq(6), eq(7), eq(501L), any()
        )).thenReturn(1);
        when(aiJobMapper.markSucceeded(
                eq(88L), eq(JOB_TOKEN), any(),
                eq("LOCAL_DEMO"), eq(100L), any()
        )).thenReturn(1);

        service.complete(
                job,
                run,
                step,
                "token-7",
                AgentStepOutput.finalReport(
                        AgentArtifactType.FINAL_REPORT,
                        result,
                        "报告完成"
                ),
                30,
                100
        );

        ArgumentCaptor<String> resultJson = ArgumentCaptor.forClass(String.class);
        verify(aiJobMapper).markSucceeded(
                eq(88L),
                eq(JOB_TOKEN),
                resultJson.capture(),
                eq("LOCAL_DEMO"),
                eq(100L),
                any()
        );
        assertThat(resultJson.getValue()).contains("\"score\":88");
        verify(runMapper).markSucceeded(eq(301L), eq(6), eq(7), eq(501L), any());
        verify(runMapper, never()).advanceCheckpoint(any(), anyInt(), anyInt(), any());
        verify(aiJobMapper, never()).touchRunning(
                any(), anyString(), any()
        );
    }

    @Test
    void shouldRejectFinalStepWithoutCompatibleAiJobResult() {
        AgentRunEntity run = run(6, AgentRunStatus.RUNNING);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        stubArtifactInsert();
        when(stepMapper.markSucceeded(
                eq(407L), eq("token-7"), any(), eq(501L), anyLong(), any()
        )).thenReturn(1);

        assertThatIllegalStateException()
                .isThrownBy(() -> service.complete(
                        job(),
                        run,
                        step(7, AgentStepType.GENERATE_REPORT),
                        "token-7",
                        AgentStepOutput.checkpoint(
                                AgentArtifactType.FINAL_REPORT,
                                Map.of("incomplete", true),
                                "错误报告"
                        ),
                        1,
                        1
                ))
                .withMessageContaining("最后一步");

        verify(runMapper, never()).markSucceeded(any(), anyInt(), anyInt(), any(), any());
        verify(aiJobMapper, never()).markSucceeded(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldPersistStepRunAndOuterJobFailureUsingTheSameError() {
        AgentRunEntity run = run(2, AgentRunStatus.RUNNING);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.markFailed(
                eq(403L),
                eq("token-3"),
                eq("UPSTREAM_SERVICE_ERROR"),
                eq("模型暂不可用"),
                eq(30L),
                any()
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L), eq("UPSTREAM_SERVICE_ERROR"), eq("模型暂不可用"), any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("UPSTREAM_SERVICE_ERROR"),
                eq("模型暂不可用"),
                eq(100L),
                any()
        )).thenReturn(1);

        service.fail(
                job(),
                301L,
                403L,
                "token-3",
                "UPSTREAM_SERVICE_ERROR",
                "模型暂不可用",
                30,
                100
        );

        verify(stepMapper).markFailed(
                eq(403L),
                eq("token-3"),
                eq("UPSTREAM_SERVICE_ERROR"),
                eq("模型暂不可用"),
                eq(30L),
                any()
        );
        verify(runMapper).markFailed(
                eq(301L), eq("UPSTREAM_SERVICE_ERROR"), eq("模型暂不可用"), any()
        );
        verify(aiJobMapper).markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("UPSTREAM_SERVICE_ERROR"),
                eq("模型暂不可用"),
                eq(100L),
                any()
        );
    }

    @Test
    void shouldDiscardLateFailureAfterRunWasCancelled() {
        when(runMapper.findByIdForUpdate(301L))
                .thenReturn(run(2, AgentRunStatus.CANCELLED));

        assertSuperseded(() -> service.fail(
                job(),
                301L,
                403L,
                "old-token",
                "INTERNAL_ERROR",
                "迟到错误",
                1,
                1
        ));

        verify(stepMapper, never()).markFailed(any(), any(), any(), any(), anyLong(), any());
        verify(runMapper, never()).markFailed(any(), any(), any(), any());
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldDiscardLateFailureWhenExecutionTokenWasReplaced() {
        when(runMapper.findByIdForUpdate(301L))
                .thenReturn(run(2, AgentRunStatus.RUNNING));
        when(stepMapper.markFailed(
                eq(403L), eq("old-token"), any(), any(), anyLong(), any()
        )).thenReturn(0);

        assertSuperseded(() -> service.fail(
                job(),
                301L,
                403L,
                "old-token",
                "INTERNAL_ERROR",
                "迟到错误",
                1,
                1
        ));

        verify(runMapper, never()).markFailed(any(), any(), any(), any());
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    private void stubArtifactInsert() {
        when(artifactCodec.encode(any())).thenReturn(
                new AgentArtifactCodec.EncodedArtifact("{\"valid\":true}", "hash")
        );
        doAnswer(invocation -> {
            AgentArtifactEntity artifact = invocation.getArgument(0);
            artifact.setId(501L);
            return 1;
        }).when(artifactMapper).insert((AgentArtifactEntity) any());
    }

    private AgentCheckpointService transactional(
            AgentCheckpointService target,
            PlatformTransactionManager transactionManager
    ) {
        TransactionInterceptor interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactionManager);
        interceptor.setTransactionAttributeSource(
                new AnnotationTransactionAttributeSource()
        );
        interceptor.afterPropertiesSet();
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.addAdvice(interceptor);
        return (AgentCheckpointService) proxy.getProxy();
    }

    private void assertSuperseded(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(AgentExecutionSupersededException.class);
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setExecutionToken(JOB_TOKEN);
        return job;
    }

    private AgentRunEntity run(int checkpoint, AgentRunStatus status) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setStatus(status.name());
        run.setWorkflowVersion(AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION);
        run.setCheckpointStepNo(checkpoint);
        run.setTotalSteps(7);
        return run;
    }

    private AgentStepEntity step(int stepNo, AgentStepType type) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(400L + stepNo);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(type.name());
        step.setStatus(AgentStepStatus.RUNNING.name());
        return step;
    }

    private AgentRunInputEntity runInput() {
        AgentRunInputEntity input = new AgentRunInputEntity();
        input.setRunId(301L);
        input.setResumeContentVersion("rv_" + "a".repeat(64));
        input.setResumeTextSha256("a".repeat(64));
        input.setJdContentVersion("jdv_" + "b".repeat(64));
        input.setJdTextSha256("b".repeat(64));
        input.setExtractionVersion("pdfbox-flat-v1");
        return input;
    }

    private ResumeEvidenceModels.Evidence evidence() {
        String source = "技能：Java";
        String sourceHash = AgentToolHashing.sha256(source);
        String resumeVersion = runInput().getResumeContentVersion();
        String evidenceId = "ev_" + AgentToolHashing.sha256(
                "7|" + resumeVersion + "|0|" + source.length() + "|" + sourceHash
        );
        return new ResumeEvidenceModels.Evidence(
                evidenceId,
                ResumeEvidenceModels.EvidenceType.SKILL,
                "技能",
                source,
                sourceHash,
                0,
                source.length(),
                1,
                1,
                null,
                List.of("java"),
                List.of()
        );
    }

    private ToolArtifactEnvelope<ResumeEvidenceModels.EvidenceSet>
            evidenceEnvelope(ResumeEvidenceModels.Evidence evidence) {
        AgentRunInputEntity input = runInput();
        var contract = AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR;
        return new ToolArtifactEnvelope<>(
                contract.toolName(),
                contract.toolVersion(),
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                List.of(500L),
                "c".repeat(64),
                input.getResumeContentVersion(),
                null,
                new ResumeEvidenceModels.EvidenceSet(
                        7L,
                        input.getResumeContentVersion(),
                        input.getResumeTextSha256(),
                        List.of(evidence)
                )
        );
    }

    private ResumeEvidenceEntity anchor(
            String evidenceId,
            String sourceTextSha256
    ) {
        ResumeEvidenceModels.Evidence evidence = evidence();
        ResumeEvidenceEntity anchor = new ResumeEvidenceEntity();
        anchor.setEvidenceId(evidenceId);
        anchor.setOwnerUsername("alice");
        anchor.setResumeId(7L);
        anchor.setResumeContentVersion(runInput().getResumeContentVersion());
        anchor.setSourceText(evidence.sourceText());
        anchor.setSourceTextSha256(sourceTextSha256);
        anchor.setSourceStartOffset(evidence.sourceStart());
        anchor.setSourceEndOffset(evidence.sourceEnd());
        anchor.setSourceLineStart(evidence.lineStart());
        anchor.setSourceLineEnd(evidence.lineEnd());
        anchor.setSourcePage(evidence.sourcePage());
        return anchor;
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
}
