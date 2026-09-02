package com.resumeai.agent.runtime.checkpoint;

import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.tool.AgentToolExecutionException;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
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
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.agent.planning.ExecutionPlan;
import com.resumeai.agent.planning.FailurePolicy;
import com.resumeai.agent.planning.PlannedNode;
import com.resumeai.agent.planning.PlannerSource;
import com.resumeai.agent.planning.RunBudgetSnapshot;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A3 计划物化、ToolCall 终态和有限重试的复合检查点测试。 */
class AgentCheckpointA3Test {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";
    private AgentRunMapper runMapper;
    private AgentStepMapper stepMapper;
    private AgentArtifactMapper artifactMapper;
    private AiJobMapper aiJobMapper;
    private AgentArtifactCodec artifactCodec;
    private AgentPlanningPersistenceService planningPersistence;
    private AgentToolCallPersistenceService toolCallPersistence;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentRuntimeProperties properties;
    private AgentCheckpointService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        artifactMapper = mock(AgentArtifactMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        artifactCodec = mock(AgentArtifactCodec.class);
        planningPersistence = mock(AgentPlanningPersistenceService.class);
        toolCallPersistence = mock(AgentToolCallPersistenceService.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        when(stepMapper.currentDatabaseTime())
                .thenReturn(LocalDateTime.now());
        properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        properties.setRetryInitialBackoffMs(10);
        properties.setRetryMaxBackoffMs(20);
        when(aiJobMapper.lockActiveClaim(88L, JOB_TOKEN)).thenReturn(88L);
        service = new AgentCheckpointService(
                runMapper,
                stepMapper,
                artifactMapper,
                aiJobMapper,
                new FixedAgentWorkflowDefinition(properties),
                artifactCodec,
                new ObjectMapper().findAndRegisterModules(),
                mock(AgentRunInputService.class),
                mock(ResumeEvidenceService.class),
                planningPersistence,
                toolCallPersistence,
                runPolicyMapper,
                stepPolicyMapper,
                properties,
                mock(HumanConfirmationPersistenceService.class)
        );
    }

    @Test
    void shouldMaterializeAllSixPlanNodesBeforeCommittingPlanCheckpoint() {
        ExecutionPlan plan = plan();
        AgentRunEntity run = run(1);
        AgentStepEntity planStep = step(
                2,
                AgentStepType.PLAN,
                AgentStepStatus.RUNNING,
                1
        );
        stubCheckpointArtifact(plan);
        AtomicLong stepId = new AtomicLong(602L);
        doAnswer(invocation -> {
            AgentStepEntity inserted = invocation.getArgument(0);
            inserted.setId(stepId.getAndIncrement());
            return 1;
        }).when(stepMapper).insert(any(AgentStepEntity.class));
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.markSucceeded(
                eq(402L),
                eq("plan-token"),
                eq("计划已验证"),
                eq(501L),
                eq(12L),
                any()
        )).thenReturn(1);
        when(runMapper.advanceCheckpoint(
                eq(301L), eq(1), eq(2), any()
        )).thenReturn(1);
        when(aiJobMapper.touchRunning(
                eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(1);

        service.complete(
                job(),
                run,
                planStep,
                "plan-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.EXECUTION_PLAN,
                        plan,
                        "计划已验证"
                ),
                12,
                20
        );

        ArgumentCaptor<AgentStepEntity> insertedSteps =
                ArgumentCaptor.forClass(AgentStepEntity.class);
        verify(stepMapper, org.mockito.Mockito.times(6))
                .insert(insertedSteps.capture());
        assertThat(insertedSteps.getAllValues())
                .extracting(AgentStepEntity::getStepNo)
                .containsExactly(3, 4, 5, 6, 7, 8);
        assertThat(insertedSteps.getAllValues())
                .extracting(AgentStepEntity::getStatus)
                .containsOnly(AgentStepStatus.PENDING.name());
        verify(planningPersistence).materializeAcceptedPlan(
                eq(301L),
                same(plan),
                eq(501L),
                eq(Map.of(
                        "analyze-jd", 602L,
                        "extract-evidence", 603L,
                        "analyze-gap", 604L,
                        "rewrite-resume", 605L,
                        "fact-check", 606L,
                        "generate-report", 607L
                ))
        );

        InOrder order = inOrder(
                artifactMapper,
                stepMapper,
                planningPersistence,
                runMapper
        );
        order.verify(artifactMapper).insert(any(AgentArtifactEntity.class));
        order.verify(stepMapper, org.mockito.Mockito.times(6))
                .insert(any(AgentStepEntity.class));
        order.verify(planningPersistence).materializeAcceptedPlan(
                eq(301L),
                same(plan),
                eq(501L),
                any()
        );
        order.verify(stepMapper).markSucceeded(
                eq(402L),
                eq("plan-token"),
                any(),
                eq(501L),
                eq(12L),
                any()
        );
        order.verify(runMapper).advanceCheckpoint(
                eq(301L), eq(1), eq(2), any()
        );
    }

    @Test
    void shouldRollbackWholePlanCheckpointWhenCompanionMaterializationFails() {
        ExecutionPlan plan = plan();
        AgentRunEntity run = run(1);
        stubCheckpointArtifact(plan);
        AtomicLong stepId = new AtomicLong(602L);
        doAnswer(invocation -> {
            AgentStepEntity inserted = invocation.getArgument(0);
            inserted.setId(stepId.getAndIncrement());
            return 1;
        }).when(stepMapper).insert(any(AgentStepEntity.class));
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        doThrow(new IllegalStateException("dependency insert failed"))
                .when(planningPersistence)
                .materializeAcceptedPlan(
                        eq(301L),
                        same(plan),
                        eq(501L),
                        any()
                );

        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional =
                transactional(service, transactionManager);

        assertThatThrownBy(() -> transactional.complete(
                job(),
                run,
                step(2, AgentStepType.PLAN, AgentStepStatus.RUNNING, 1),
                "plan-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.EXECUTION_PLAN,
                        plan,
                        "计划已验证"
                ),
                12,
                20
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dependency insert failed");

        verify(transactionManager).rollback(transaction);
        verify(transactionManager, never()).commit(transaction);
        verify(stepMapper, never()).markSucceeded(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(runMapper, never()).advanceCheckpoint(
                any(), anyInt(), anyInt(), any()
        );
    }

    @Test
    void shouldRejectControlledCheckpointWhenFrozenRunDeadlineHasExpired() {
        ExecutionPlan plan = plan();
        AgentRunEntity run = run(1);
        stubCheckpointArtifact(plan);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(LocalDateTime.now().minusSeconds(1)));

        assertThatThrownBy(() -> service.complete(
                job(),
                run,
                step(2, AgentStepType.PLAN, AgentStepStatus.RUNNING, 1),
                "plan-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.EXECUTION_PLAN,
                        plan,
                        "迟到计划"
                ),
                12,
                20
        )).isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("执行期限已到")
                .hasMessageContaining("拒绝迟到检查点");

        verify(artifactCodec, never()).encode(any());
        verify(artifactMapper, never()).insert(any(AgentArtifactEntity.class));
        verify(planningPersistence, never()).materializeAcceptedPlan(
                any(), any(), any(), any()
        );
        verify(stepMapper, never()).markSucceeded(
                any(), any(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldRejectLatePlanCheckpointAtTheFrozenControlStepDeadline() {
        ExecutionPlan plan = plan();
        AgentRunEntity run = run(1);
        AgentStepEntity latePlan = step(
                2,
                AgentStepType.PLAN,
                AgentStepStatus.RUNNING,
                1
        );
        latePlan.setStartedTime(LocalDateTime.now().minusSeconds(46));
        latePlan.setUpdateTime(latePlan.getStartedTime());
        stubCheckpointArtifact(plan);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);

        assertThatThrownBy(() -> service.complete(
                job(),
                run,
                latePlan,
                "plan-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.EXECUTION_PLAN,
                        plan,
                        "迟到计划"
                ),
                46_000,
                46_000
        )).isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("步骤执行租约已到");

        verify(artifactCodec, never()).encode(any());
        verify(artifactMapper, never()).insert(any(AgentArtifactEntity.class));
        verify(stepMapper, never()).markSucceeded(
                any(), any(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldConvergeOnlyTheSameRolledBackClaimAttempt() {
        AgentRunEntity run = run(2);
        AgentStepEntity pending = step(
                3,
                AgentStepType.ANALYZE_JD,
                AgentStepStatus.PENDING,
                0
        );
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.findByIdForUpdate(403L)).thenReturn(pending);
        when(stepMapper.markUnfinishedFailed(
                eq(301L),
                eq(403L),
                eq("INTERNAL_ERROR"),
                any(),
                eq(0L),
                any()
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L), eq("INTERNAL_ERROR"), any(), any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L), eq(JOB_TOKEN), eq("INTERNAL_ERROR"),
                any(), eq(10L), any()
        )).thenReturn(1);

        service.failBeforeExecution(
                job(),
                301L,
                403L,
                "attempt-token",
                0,
                "INTERNAL_ERROR",
                "安全失败",
                10
        );

        verify(toolCallPersistence).cancelInTransaction(301L);
        verify(stepMapper).cancelOtherRunning(eq(301L), eq(403L), any());
        verify(stepPolicyMapper).clearLeasesByRun(eq(301L), any());
        verify(runMapper).markFailed(
                eq(301L), eq("INTERNAL_ERROR"), any(), any()
        );
        verify(aiJobMapper).markFailed(
                eq(88L), eq(JOB_TOKEN), eq("INTERNAL_ERROR"),
                any(), eq(10L), any()
        );
    }

    @Test
    void shouldNotLetLateClaimFailureOverwriteANewerExecutionToken() {
        AgentRunEntity run = run(2);
        AgentStepEntity claimedByNewWorker = step(
                3,
                AgentStepType.ANALYZE_JD,
                AgentStepStatus.RUNNING,
                1
        );
        claimedByNewWorker.setExecutionToken("new-worker-token");
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.findByIdForUpdate(403L))
                .thenReturn(claimedByNewWorker);

        assertThatThrownBy(() -> service.failBeforeExecution(
                job(),
                301L,
                403L,
                "old-worker-token",
                0,
                "INTERNAL_ERROR",
                "安全失败",
                10
        )).isInstanceOf(AgentExecutionSupersededException.class);

        verify(toolCallPersistence, never()).cancelInTransaction(any());
        verify(stepMapper, never()).markUnfinishedFailed(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(runMapper, never()).markFailed(any(), any(), any(), any());
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldAtomicallyConvergeUnexpectedOuterFailureForAnExistingRun() {
        AgentRunEntity run = run(5);
        AgentStepEntity active = step(
                6,
                AgentStepType.REWRITE_RESUME,
                AgentStepStatus.RUNNING,
                1
        );
        when(runMapper.findByAiJobId(88L)).thenReturn(run);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.findFirstUnfinishedForUpdate(301L))
                .thenReturn(active);
        when(stepMapper.markUnfinishedFailed(
                eq(301L),
                eq(406L),
                eq("INTERNAL_ERROR"),
                eq("Agent 内部状态异常，已安全终止本次执行"),
                eq(0L),
                any()
        )).thenReturn(1);
        when(runMapper.markActiveFailed(
                eq(301L),
                eq("INTERNAL_ERROR"),
                eq("Agent 内部状态异常，已安全终止本次执行"),
                any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("INTERNAL_ERROR"),
                eq("Agent 内部状态异常，已安全终止本次执行"),
                eq(50L),
                any()
        )).thenReturn(1);

        assertThat(service.convergeUnexpectedFailure(
                job(),
                "INTERNAL_ERROR",
                "must-not-leak",
                50
        )).isTrue();

        verify(toolCallPersistence).cancelInTransaction(301L);
        verify(stepMapper).markUnfinishedFailed(
                eq(301L), eq(406L), eq("INTERNAL_ERROR"), any(), eq(0L), any()
        );
        verify(stepMapper).cancelOtherRunning(eq(301L), eq(406L), any());
        verify(stepPolicyMapper).clearLeasesByRun(eq(301L), any());
        verify(runMapper).markActiveFailed(
                eq(301L), eq("INTERNAL_ERROR"), any(), any()
        );
        verify(aiJobMapper).markFailed(
                eq(88L), eq(JOB_TOKEN), eq("INTERNAL_ERROR"),
                any(), eq(50L), any()
        );
    }

    @Test
    void shouldNotLetAnOldJobTokenConvergeOrCancelANewerClaim() {
        AiJobEntity oldWorkerJob = job();
        oldWorkerJob.setExecutionToken("old-job-token");
        AgentRunEntity run = run(5);
        when(runMapper.findByAiJobId(88L)).thenReturn(run);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.lockActiveClaim(88L, "old-job-token"))
                .thenReturn(null);

        assertThatThrownBy(() -> service.convergeUnexpectedFailure(
                oldWorkerJob,
                "INTERNAL_ERROR",
                "旧 Worker 的迟到异常",
                50
        )).isInstanceOf(AgentExecutionSupersededException.class);

        verify(toolCallPersistence, never()).cancelInTransaction(any());
        verify(stepMapper, never()).markUnfinishedFailed(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(stepMapper, never()).cancelOtherRunning(any(), any(), any());
        verify(stepPolicyMapper, never()).clearLeasesByRun(any(), any());
        verify(runMapper, never()).markActiveFailed(any(), any(), any(), any());
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldCompleteToolCallInsideSuccessfulArtifactCheckpoint() {
        AgentRunEntity run = run(2);
        AgentStepEntity step = step(
                3,
                AgentStepType.ANALYZE_JD,
                AgentStepStatus.RUNNING,
                1
        );
        ToolArtifactEnvelope<String> envelope = envelope(
                AgentToolContracts.JD_ANALYZER,
                "jd-profile"
        );
        stubCheckpointArtifact(envelope);
        AgentStepPolicyEntity activePolicy = stepPolicy(2);
        activePolicy.setStepId(403L);
        activePolicy.setLeaseExpiresTime(
                LocalDateTime.now().plusMinutes(1)
        );
        when(stepPolicyMapper.findByStepId(403L)).thenReturn(activePolicy);
        when(stepPolicyMapper.clearLease(eq(403L), any())).thenReturn(1);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.markSucceeded(
                eq(403L),
                eq("tool-token"),
                eq("JD 已分析"),
                eq(501L),
                eq(12L),
                any()
        )).thenReturn(1);
        when(runMapper.advanceCheckpoint(
                eq(301L), eq(2), eq(3), any()
        )).thenReturn(1);
        when(aiJobMapper.touchRunning(
                eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(1);

        service.complete(
                job(),
                run,
                step,
                "tool-token",
                AgentStepOutput.checkpoint(
                        AgentArtifactType.JD_PROFILE,
                        envelope,
                        "JD 已分析"
                ).withToolCall(901L, 9, "DETERMINISTIC"),
                12,
                20
        );

        ArgumentCaptor<AgentToolCallPersistenceService.SuccessCommand> command =
                ArgumentCaptor.forClass(
                        AgentToolCallPersistenceService.SuccessCommand.class
                );
        verify(toolCallPersistence).completeInCheckpoint(command.capture());
        assertThat(command.getValue()).isEqualTo(
                new AgentToolCallPersistenceService.SuccessCommand(
                        901L,
                        301L,
                        403L,
                        "tool-token",
                        "d".repeat(64),
                        501L,
                        "DETERMINISTIC",
                        9
                )
        );
        InOrder order = inOrder(
                artifactMapper,
                toolCallPersistence,
                stepMapper
        );
        order.verify(artifactMapper).insert(any(AgentArtifactEntity.class));
        order.verify(toolCallPersistence).completeInCheckpoint(any());
        order.verify(stepMapper).markSucceeded(
                eq(403L),
                eq("tool-token"),
                any(),
                eq(501L),
                eq(12L),
                any()
        );
    }

    @Test
    void shouldFailRunningToolCallWithStepRunAndJobInGenericFailureTransaction() {
        AgentRunEntity run = run(5);
        AgentStepEntity step = step(
                6,
                AgentStepType.REWRITE_RESUME,
                AgentStepStatus.RUNNING,
                1
        );
        step.setExecutionToken("tool-token");
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.findByIdForUpdate(406L)).thenReturn(step);
        when(stepPolicyMapper.findByStepId(406L))
                .thenReturn(stepPolicy(2));
        when(toolCallPersistence.failRunningAtCheckpoint(
                301L,
                406L,
                "tool-token",
                37
        )).thenReturn(1);
        when(stepMapper.markFailed(
                eq(406L),
                eq("tool-token"),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                eq(37L),
                any()
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                eq(100L),
                any()
        )).thenReturn(1);
        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional =
                transactional(service, transactionManager);

        transactional.fail(
                job(),
                301L,
                406L,
                "tool-token",
                "INTERNAL_ERROR",
                "安全失败摘要",
                37,
                100
        );

        InOrder order = inOrder(
                toolCallPersistence,
                stepMapper,
                stepPolicyMapper,
                runMapper,
                aiJobMapper
        );
        order.verify(toolCallPersistence).failRunningAtCheckpoint(
                301L,
                406L,
                "tool-token",
                37
        );
        order.verify(stepMapper).markFailed(
                eq(406L),
                eq("tool-token"),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                eq(37L),
                any()
        );
        order.verify(toolCallPersistence).cancelInTransaction(301L);
        order.verify(stepMapper).cancelOtherRunning(
                eq(301L),
                eq(406L),
                any()
        );
        order.verify(stepPolicyMapper).clearLeasesByRun(eq(301L), any());
        order.verify(runMapper).markFailed(
                eq(301L),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                any()
        );
        order.verify(aiJobMapper).markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("INTERNAL_ERROR"),
                eq("安全失败摘要"),
                eq(100L),
                any()
        );
        verify(stepMapper, never()).cancelUnfinished(any(), any());
        verify(transactionManager).commit(transaction);
        verify(transactionManager, never()).rollback(transaction);
    }

    @Test
    void shouldScheduleOnlyFiniteRetryWhileFrozenBudgetsAllowIt() {
        LocalDateTime deadline = LocalDateTime.now().plusMinutes(1);
        AgentRunEntity run = run(5);
        AgentStepEntity step = step(
                6,
                AgentStepType.REWRITE_RESUME,
                AgentStepStatus.RUNNING,
                1
        );
        step.setExecutionToken("tool-token");
        stubToolFailureContext(run, step, stepPolicy(2), runPolicy(deadline));
        when(stepMapper.scheduleRetry(
                eq(406L),
                eq("tool-token"),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                eq(17L),
                any()
        )).thenReturn(1);
        when(stepPolicyMapper.scheduleRetry(eq(406L), any(), any()))
                .thenReturn(1);
        when(aiJobMapper.touchRunning(
                eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(1);

        AgentCheckpointService.ToolFailureOutcome outcome = service.failTool(
                job(),
                301L,
                406L,
                "tool-token",
                retryableFailure(),
                100
        );

        assertThat(outcome.retryScheduled()).isTrue();
        assertThat(outcome.retryDelayMs()).isEqualTo(10);
        verify(toolCallPersistence).failInExecution(any());
        verify(stepMapper, never()).markFailed(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(runMapper, never()).markFailed(any(), any(), any(), any());
    }

    @Test
    void shouldBecomeTerminalAfterFrozenAttemptBudgetIsExhausted() {
        LocalDateTime deadline = LocalDateTime.now().plusMinutes(1);
        AgentRunEntity run = run(5);
        AgentStepEntity step = step(
                6,
                AgentStepType.REWRITE_RESUME,
                AgentStepStatus.RUNNING,
                2
        );
        step.setExecutionToken("tool-token");
        stubToolFailureContext(run, step, stepPolicy(2), runPolicy(deadline));
        when(stepMapper.markFailed(
                eq(406L),
                eq("tool-token"),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                eq(17L),
                any()
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                eq(100L),
                any()
        )).thenReturn(1);
        when(stepPolicyMapper.clearLease(eq(406L), any())).thenReturn(1);

        AgentCheckpointService.ToolFailureOutcome outcome = service.failTool(
                job(),
                301L,
                406L,
                "tool-token",
                retryableFailure(),
                100
        );

        assertThat(outcome.retryScheduled()).isFalse();
        verify(stepMapper, never()).scheduleRetry(
                any(), any(), any(), any(), anyLong(), any()
        );
        verify(stepPolicyMapper, never()).scheduleRetry(any(), any(), any());
        verify(stepMapper).markFailed(
                eq(406L),
                eq("tool-token"),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                eq(17L),
                any()
        );
        verify(runMapper).markFailed(
                eq(301L),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                any()
        );
        verify(aiJobMapper).markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("TOOL_UPSTREAM_UNAVAILABLE"),
                any(),
                eq(100L),
                any()
        );
    }

    @Test
    void shouldAtomicallyExpireControlledRunInAuditSafeOrder() {
        LocalDateTime databaseNow = LocalDateTime.now();
        AgentRunEntity run = run(5);
        when(stepMapper.currentDatabaseTime()).thenReturn(databaseNow);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(databaseNow.minusSeconds(1)));
        when(stepMapper.failFirstUnfinishedByDeadline(eq(301L), any()))
                .thenReturn(1);
        when(stepPolicyMapper.clearLeasesByRun(eq(301L), any()))
                .thenReturn(2);
        when(runMapper.markFailed(
                eq(301L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                eq(321L),
                any()
        )).thenReturn(1);

        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional =
                transactional(service, transactionManager);

        assertThat(transactional.expireControlledRunIfNeeded(
                job(),
                301L,
                321
        )).isTrue();

        InOrder order = inOrder(
                toolCallPersistence,
                stepMapper,
                stepPolicyMapper,
                runMapper,
                aiJobMapper
        );
        order.verify(toolCallPersistence).cancelInTransaction(301L);
        order.verify(stepMapper).failFirstUnfinishedByDeadline(
                eq(301L),
                any()
        );
        order.verify(stepPolicyMapper).clearLeasesByRun(eq(301L), any());
        order.verify(runMapper).markFailed(
                eq(301L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        );
        order.verify(aiJobMapper).markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                eq(321L),
                any()
        );
        verify(transactionManager).commit(transaction);
        verify(transactionManager, never()).rollback(transaction);
    }

    @Test
    void shouldRemainIdempotentAndMutationFreeBeforeControlledDeadline() {
        AgentRunEntity run = run(5);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(LocalDateTime.now().plusMinutes(5)));

        assertThat(service.expireControlledRunIfNeeded(job(), 301L, 10))
                .isFalse();
        assertThat(service.expireControlledRunIfNeeded(job(), 301L, 20))
                .isFalse();

        verify(toolCallPersistence, never()).cancelInTransaction(any());
        verify(stepMapper, never()).failFirstUnfinishedByDeadline(any(), any());
        verify(stepPolicyMapper, never()).clearLeasesByRun(any(), any());
        verify(runMapper, never()).markFailed(any(), any(), any(), any());
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldLetSchedulerExpireAnyActiveJobGenerationWithoutRequeueing() {
        AgentRunEntity run = run(8);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.lockActiveForDeadline(88L)).thenReturn(88L);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(LocalDateTime.now().minusSeconds(1)));
        // 异常恢复场景可能全部 Step 已完成但 Run 尚未提交终态。
        when(stepMapper.failFirstUnfinishedByDeadline(eq(301L), any()))
                .thenReturn(0);
        when(runMapper.markFailed(
                eq(301L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        )).thenReturn(1);
        when(aiJobMapper.markDeadlineFailed(
                eq(88L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        )).thenReturn(1);

        assertThat(service.expireControlledRunFromScheduler(301L))
                .isTrue();

        InOrder order = inOrder(
                toolCallPersistence,
                stepMapper,
                stepPolicyMapper,
                runMapper,
                aiJobMapper
        );
        order.verify(toolCallPersistence).cancelInTransaction(301L);
        order.verify(stepMapper).failFirstUnfinishedByDeadline(
                eq(301L),
                any()
        );
        order.verify(stepMapper).cancelUnfinished(eq(301L), any());
        order.verify(stepPolicyMapper).clearLeasesByRun(eq(301L), any());
        order.verify(runMapper).markFailed(
                eq(301L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        );
        order.verify(aiJobMapper).markDeadlineFailed(
                eq(88L),
                eq("AGENT_RUN_DEADLINE_EXCEEDED"),
                eq("Agent Run 已超过冻结的执行期限"),
                any()
        );
        verify(aiJobMapper, never()).deferAfterTransientFailure(
                any(),
                anyString(),
                any()
        );
    }

    @Test
    void shouldRollbackSchedulerDeadlineChainWhenJobTerminalWriteFails() {
        AgentRunEntity run = run(5);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.lockActiveForDeadline(88L)).thenReturn(88L);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(LocalDateTime.now().minusSeconds(1)));
        when(stepMapper.failFirstUnfinishedByDeadline(eq(301L), any()))
                .thenReturn(1);
        when(runMapper.markFailed(any(), any(), any(), any()))
                .thenReturn(1);
        when(aiJobMapper.markDeadlineFailed(any(), any(), any(), any()))
                .thenReturn(0);
        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);
        AgentCheckpointService transactional =
                transactional(service, transactionManager);

        assertThatThrownBy(() ->
                transactional.expireControlledRunFromScheduler(301L)
        ).isInstanceOf(AgentExecutionSupersededException.class);

        verify(transactionManager).rollback(transaction);
        verify(transactionManager, never()).commit(transaction);
    }

    private void stubCheckpointArtifact(Object content) {
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(LocalDateTime.now().plusMinutes(5)));
        when(artifactCodec.encode(same(content))).thenReturn(
                new AgentArtifactCodec.EncodedArtifact(
                        "{\"checkpoint\":true}",
                        "d".repeat(64)
                )
        );
        doAnswer(invocation -> {
            AgentArtifactEntity artifact = invocation.getArgument(0);
            artifact.setId(501L);
            return 1;
        }).when(artifactMapper).insert(any(AgentArtifactEntity.class));
    }

    private void stubToolFailureContext(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepPolicyEntity stepPolicy,
            AgentRunPolicyEntity runPolicy
    ) {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.findByIdForUpdate(406L)).thenReturn(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(stepPolicy);
        when(runPolicyMapper.findByRunIdForUpdate(301L)).thenReturn(runPolicy);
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

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setExecutionToken(JOB_TOKEN);
        return job;
    }

    private AgentRunEntity run(int checkpoint) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setResumeId(7L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        run.setCheckpointStepNo(checkpoint);
        run.setTotalSteps(8);
        return run;
    }

    private AgentStepEntity step(
            int stepNo,
            AgentStepType type,
            AgentStepStatus status,
            int attemptCount
    ) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(400L + stepNo);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(type.name());
        step.setStatus(status.name());
        step.setAttemptCount(attemptCount);
        step.setExecutionToken(
                type == AgentStepType.PLAN ? "plan-token" : "tool-token"
        );
        step.setStartedTime(LocalDateTime.now().minusSeconds(1));
        step.setUpdateTime(step.getStartedTime());
        return step;
    }

    private AgentStepPolicyEntity stepPolicy(int maxAttempts) {
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(406L);
        policy.setRunId(301L);
        policy.setMaxAttempts(maxAttempts);
        policy.setModelCallCost(1);
        policy.setFailurePolicy(FailurePolicy.RETRY_THEN_FAIL.name());
        policy.setLeaseExpiresTime(LocalDateTime.now().plusMinutes(1));
        return policy;
    }

    private AgentRunPolicyEntity runPolicy(LocalDateTime deadline) {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setUsedToolCalls(1);
        policy.setMaxToolCalls(8);
        policy.setUsedModelCalls(1);
        policy.setMaxModelCalls(2);
        policy.setStepTimeoutMs(45_000L);
        policy.setDeadlineAt(deadline);
        return policy;
    }

    private AgentToolExecutionException retryableFailure() {
        return new AgentToolExecutionException(
                901L,
                ToolCallStatus.FAILED,
                "TOOL_UPSTREAM_UNAVAILABLE",
                true,
                17,
                new IllegalStateException("redacted")
        );
    }

    private ToolArtifactEnvelope<String> envelope(
            AgentToolContract contract,
            String data
    ) {
        return new ToolArtifactEnvelope<>(
                contract.toolName(),
                contract.toolVersion(),
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                List.of(500L),
                "a".repeat(64),
                "rv_" + "b".repeat(64),
                "jdv_" + "c".repeat(64),
                data
        );
    }

    private ExecutionPlan plan() {
        List<PlannedNode> nodes = List.of(
                node(3, "analyze-jd", AgentStepType.ANALYZE_JD,
                        AgentArtifactType.JD_PROFILE,
                        AgentToolContracts.JD_ANALYZER, List.of(), 5_000, 1, 0),
                node(4, "extract-evidence", AgentStepType.EXTRACT_EVIDENCE,
                        AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                        AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR,
                        List.of(), 10_000, 1, 0),
                node(5, "analyze-gap", AgentStepType.ANALYZE_GAP,
                        AgentArtifactType.GAP_ANALYSIS,
                        AgentToolContracts.GAP_ANALYZER,
                        List.of("analyze-jd", "extract-evidence"),
                        5_000, 1, 0),
                node(6, "rewrite-resume", AgentStepType.REWRITE_RESUME,
                        AgentArtifactType.REWRITE_DRAFT,
                        AgentToolContracts.RESUME_DRAFT_GENERATOR,
                        List.of("analyze-gap"), 45_000, 2, 1),
                node(7, "fact-check", AgentStepType.FACT_CHECK,
                        AgentArtifactType.FACT_CHECK_REPORT,
                        AgentToolContracts.STRUCTURE_FACT_CHECKER,
                        List.of("analyze-gap", "rewrite-resume"),
                        5_000, 1, 0),
                node(8, "generate-report", AgentStepType.GENERATE_REPORT,
                        AgentArtifactType.FINAL_REPORT,
                        AgentToolContracts.REPORT_ASSEMBLER,
                        List.of("fact-check"), 5_000, 1, 0)
        );
        return new ExecutionPlan(
                "1.0.0",
                1,
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION,
                "controlled-planner-v1",
                "controlled-policy-v1",
                PlannerSource.RULE,
                "e".repeat(64),
                new RunBudgetSnapshot(8, 8, 2, 600_000, 45_000, 2),
                nodes,
                "f".repeat(64)
        );
    }

    private PlannedNode node(
            int stepNo,
            String nodeId,
            AgentStepType stepType,
            AgentArtifactType artifactType,
            AgentToolContract contract,
            List<String> dependsOn,
            long timeoutMs,
            int maxAttempts,
            int modelCallCost
    ) {
        return new PlannedNode(
                stepNo,
                nodeId,
                stepType,
                contract.toolName(),
                contract.toolVersion(),
                artifactType,
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                dependsOn,
                timeoutMs,
                maxAttempts,
                modelCallCost,
                FailurePolicy.RETRY_THEN_FAIL
        );
    }
}
