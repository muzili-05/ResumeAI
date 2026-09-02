package com.resumeai.agent.service.runtime.recovery;

import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.service.runtime.lease.AgentStepLeaseService;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 回收顺序必须先废弃 ToolCall，再释放 Step token 和策略租约。 */
class AgentLeaseRecoveryServiceTest {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";

    private AgentRunMapper runMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepMapper stepMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentToolCallPersistenceService toolCallPersistence;
    private AiJobMapper aiJobMapper;
    private AgentRuntimeProperties properties;
    private AgentLeaseRecoveryService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        toolCallPersistence = mock(AgentToolCallPersistenceService.class);
        aiJobMapper = mock(AiJobMapper.class);
        when(aiJobMapper.lockActiveClaim(88L, JOB_TOKEN)).thenReturn(88L);
        properties = new AgentRuntimeProperties();
        properties.setStaleAfterMs(10_000);
        service = new AgentLeaseRecoveryService(
                runMapper,
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper,
                toolCallPersistence,
                aiJobMapper,
                properties
        );
    }

    @Test
    void shouldSupersedeToolCallBeforeReleasingExpiredPolicyLease() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        AgentStepEntity step = runningStep(now.minusSeconds(2));
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(406L);
        policy.setRunId(301L);
        policy.setLeaseExpiresTime(now.minusNanos(1));
        policy.setMaxAttempts(2);
        stubRunningRun(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(policy);
        when(stepMapper.recoverStaleByToken(
                301L, 406L, "token-old", now
        )).thenReturn(1);
        when(stepPolicyMapper.recoverLease(406L, now)).thenReturn(1);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isEqualTo(1);

        InOrder order = inOrder(
                toolCallPersistence,
                stepMapper,
                stepPolicyMapper
        );
        order.verify(toolCallPersistence).supersedeInRecovery(
                301L,
                406L,
                "token-old"
        );
        order.verify(stepMapper).recoverStaleByToken(
                301L,
                406L,
                "token-old",
                now
        );
        order.verify(stepPolicyMapper).recoverLease(406L, now);
    }

    @Test
    void shouldLockRunBeforeRequeueingItsJob() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        AgentRunEntity run = runningRun();
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.recoverReadyControlledAgentJob(301L, 88L, now))
                .thenReturn(1);

        assertThat(service.requeueReadyJob(301L, now)).isTrue();

        InOrder order = inOrder(runMapper, aiJobMapper);
        order.verify(runMapper).findByIdForUpdate(301L);
        order.verify(aiJobMapper)
                .recoverReadyControlledAgentJob(301L, 88L, now);
    }

    @Test
    void shouldLockIdleCreatedRunBeforeReleasingStaleJobClaim() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        LocalDateTime cutoff = now.minusMinutes(10);
        AgentRunEntity run = runningRun();
        run.setStatus(AgentRunStatus.CREATED.name());
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.recoverStaleIdleControlledAgentJob(
                301L,
                88L,
                cutoff,
                now
        )).thenReturn(1);

        assertThat(service.requeueStaleIdleJob(
                301L,
                cutoff,
                now
        )).isTrue();

        InOrder order = inOrder(runMapper, aiJobMapper);
        order.verify(runMapper).findByIdForUpdate(301L);
        order.verify(aiJobMapper).recoverStaleIdleControlledAgentJob(
                301L,
                88L,
                cutoff,
                now
        );
    }

    @Test
    void shouldNotRecoverRunWhenJobTokenBelongsToAnOldWorker() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(aiJobMapper.lockActiveClaim(88L, "old-job-token"))
                .thenReturn(null);

        assertThatThrownBy(() -> service.recover(
                301L, 88L, "old-job-token", now
        ))
                .isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("新执行器接管");

        verifyNoInteractions(
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper,
                toolCallPersistence
        );
        verify(aiJobMapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldLeaveFreshPolicyLeaseUntouched() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        AgentStepEntity step = runningStep(now.minusHours(1));
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setLeaseExpiresTime(now.plusSeconds(1));
        policy.setMaxAttempts(2);
        stubRunningRun(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(policy);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isZero();

        verifyNoInteractions(toolCallPersistence);
        verify(stepMapper, never()).recoverStaleByToken(
                any(), any(), any(), any()
        );
        verify(stepPolicyMapper, never()).recoverLease(any(), any());
    }

    @Test
    void shouldUseFrozenControlTimeoutInsteadOfGlobalStaleThreshold() {
        LocalDateTime now = LocalDateTime.now();
        properties.setStaleAfterMs(1_000);
        AgentRunPolicyEntity runPolicy = runPolicy();
        runPolicy.setStepTimeoutMs(30_000L);
        AgentStepEntity control = controlStep(
                AgentStepStatus.RUNNING,
                1,
                "token-old",
                now.minusSeconds(2)
        );
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy);
        when(stepMapper.findRunningByRunId(301L))
                .thenReturn(List.of(control));
        when(stepMapper.findByIdForUpdate(402L)).thenReturn(control);
        when(stepPolicyMapper.findByStepId(402L)).thenReturn(null);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isZero();

        verify(stepMapper, never()).recoverStaleByToken(
                any(), any(), any(), any()
        );
        verify(stepMapper, never()).markFailed(
                any(), any(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldUseConfiguredFallbackOnlyForLegacyStepWithoutPolicy() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        AgentStepEntity step = runningStep(now.minusSeconds(11));
        stubRunningRun(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(null);
        when(stepMapper.recoverStaleByToken(
                301L, 406L, "token-old", now
        )).thenReturn(1);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isEqualTo(1);

        verifyNoInteractions(toolCallPersistence);
        verify(stepPolicyMapper, never()).recoverLease(any(), any());
    }

    @Test
    void shouldFailClosedWhenExpiredTokenChangesDuringRecovery() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 15, 0);
        AgentStepEntity step = runningStep(now.minusSeconds(2));
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setLeaseExpiresTime(now.minusSeconds(1));
        policy.setMaxAttempts(2);
        stubRunningRun(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(policy);
        when(stepMapper.recoverStaleByToken(
                301L, 406L, "token-old", now
        )).thenReturn(0);

        assertThatThrownBy(() -> service.recover(
                301L, 88L, JOB_TOKEN, now
        ))
                .isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("租约已经变化");

        verify(toolCallPersistence).supersedeInRecovery(
                301L,
                406L,
                "token-old"
        );
        verify(stepPolicyMapper, never()).recoverLease(any(), any());
    }

    @Test
    void shouldRecoverUnexhaustedControlStepAndAllowItToBeClaimedAgain() {
        LocalDateTime now = LocalDateTime.now();
        AgentRunEntity run = runningRun();
        AgentRunPolicyEntity runPolicy = runPolicy();
        runPolicy.setPlanStatus(AgentPlanStatus.PENDING.name());
        AgentStepEntity stale = controlStep(
                AgentStepStatus.RUNNING,
                1,
                "token-old",
                now.minusSeconds(11)
        );
        AgentStepEntity pending = controlStep(
                AgentStepStatus.PENDING,
                1,
                null,
                now
        );
        AgentStepEntity claimed = controlStep(
                AgentStepStatus.RUNNING,
                2,
                "token-new",
                now
        );
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy);
        when(stepMapper.findRunningByRunId(301L))
                .thenReturn(List.of(stale), List.of());
        when(stepMapper.findByIdForUpdate(402L))
                .thenReturn(stale, pending);
        when(stepPolicyMapper.findByStepId(402L)).thenReturn(null);
        when(stepMapper.recoverStaleByToken(
                301L, 402L, "token-old", now
        )).thenReturn(1);
        when(stepPolicyMapper.findByStepIdForUpdate(402L)).thenReturn(null);
        when(stepMapper.claim(eq(402L), eq("token-new"), any()))
                .thenReturn(1);
        when(stepMapper.selectById(402L)).thenReturn(claimed);
        when(stepMapper.currentDatabaseTime()).thenReturn(now);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isEqualTo(1);

        AgentStepLeaseService leaseService = new AgentStepLeaseService(
                runMapper,
                aiJobMapper,
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper
        );
        assertThat(leaseService.claim(
                88L,
                JOB_TOKEN,
                301L,
                402L,
                "token-new",
                now
        )).isSameAs(claimed);
        verify(stepMapper).recoverStaleByToken(
                301L,
                402L,
                "token-old",
                now
        );
        verify(stepMapper).claim(eq(402L), eq("token-new"), any());
    }

    @Test
    void shouldAtomicallyFailExhaustedBusinessLeaseAfterSupersedingToolCall() {
        LocalDateTime now = LocalDateTime.now();
        AgentStepEntity step = runningStep(now.minusSeconds(2));
        step.setAttemptCount(2);
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(406L);
        policy.setRunId(301L);
        policy.setLeaseExpiresTime(now.minusNanos(1));
        policy.setMaxAttempts(2);
        stubRunningRun(step);
        when(stepPolicyMapper.findByStepId(406L)).thenReturn(policy);
        when(stepMapper.markFailed(
                eq(406L),
                eq("token-old"),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                eq("步骤中断且已耗尽冻结的恢复尝试次数"),
                eq(0L),
                eq(now)
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                eq("步骤中断且已耗尽冻结的恢复尝试次数"),
                eq(now)
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                eq("步骤中断且已耗尽冻结的恢复尝试次数"),
                eq(0L),
                eq(now)
        )).thenReturn(1);
        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);
        TransactionStatus transaction = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transaction);

        assertThat(transactional(service, transactionManager).recover(
                301L,
                88L,
                JOB_TOKEN,
                now
        )).isEqualTo(1);

        InOrder order = inOrder(
                toolCallPersistence,
                stepMapper,
                stepPolicyMapper,
                runMapper,
                aiJobMapper
        );
        order.verify(toolCallPersistence).supersedeInRecovery(
                301L,
                406L,
                "token-old"
        );
        order.verify(toolCallPersistence).cancelInTransaction(301L);
        order.verify(stepMapper).markFailed(
                406L,
                "token-old",
                "AGENT_STEP_ATTEMPTS_EXHAUSTED",
                "步骤中断且已耗尽冻结的恢复尝试次数",
                0,
                now
        );
        order.verify(stepMapper).cancelUnfinished(301L, now);
        order.verify(stepPolicyMapper).clearLeasesByRun(301L, now);
        order.verify(runMapper).markFailed(
                301L,
                "AGENT_STEP_ATTEMPTS_EXHAUSTED",
                "步骤中断且已耗尽冻结的恢复尝试次数",
                now
        );
        order.verify(aiJobMapper).markFailed(
                88L,
                JOB_TOKEN,
                "AGENT_STEP_ATTEMPTS_EXHAUSTED",
                "步骤中断且已耗尽冻结的恢复尝试次数",
                0,
                now
        );
        verify(stepMapper, never()).recoverStaleByToken(
                any(), any(), any(), any()
        );
        verify(transactionManager).commit(transaction);
        verify(transactionManager, never()).rollback(transaction);
    }

    @Test
    void shouldFailExhaustedControlLeaseWithoutLeavingPendingStep() {
        LocalDateTime now = LocalDateTime.now();
        AgentStepEntity step = controlStep(
                AgentStepStatus.RUNNING,
                2,
                "token-old",
                now.minusSeconds(11)
        );
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy());
        when(stepMapper.findRunningByRunId(301L)).thenReturn(List.of(step));
        when(stepMapper.findByIdForUpdate(402L)).thenReturn(step);
        when(stepPolicyMapper.findByStepId(402L)).thenReturn(null);
        when(stepMapper.markFailed(
                eq(402L),
                eq("token-old"),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(0L),
                eq(now)
        )).thenReturn(1);
        when(runMapper.markFailed(
                eq(301L),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(now)
        )).thenReturn(1);
        when(aiJobMapper.markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(0L),
                eq(now)
        )).thenReturn(1);

        assertThat(service.recover(
                301L, 88L, JOB_TOKEN, now
        )).isEqualTo(1);

        verify(toolCallPersistence).cancelInTransaction(301L);
        verify(stepMapper, never()).recoverStaleByToken(
                any(), any(), any(), any()
        );
        verify(stepMapper).markFailed(
                eq(402L),
                eq("token-old"),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(0L),
                eq(now)
        );
        verify(stepMapper).cancelUnfinished(301L, now);
        verify(stepPolicyMapper).clearLeasesByRun(301L, now);
        verify(runMapper).markFailed(
                eq(301L),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(now)
        );
        verify(aiJobMapper).markFailed(
                eq(88L),
                eq(JOB_TOKEN),
                eq("AGENT_STEP_ATTEMPTS_EXHAUSTED"),
                any(),
                eq(0L),
                eq(now)
        );
    }

    private void stubRunningRun(AgentStepEntity step) {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy());
        when(stepMapper.findRunningByRunId(301L)).thenReturn(List.of(step));
        when(stepMapper.findByIdForUpdate(406L)).thenReturn(step);
    }

    private AgentRunEntity runningRun() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        return run;
    }

    private AgentRunPolicyEntity runPolicy() {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlanStatus(AgentPlanStatus.PENDING.name());
        policy.setStepMaxAttempts(2);
        policy.setStepTimeoutMs(10_000L);
        policy.setDeadlineAt(LocalDateTime.now().plusMinutes(5));
        return policy;
    }

    private AgentStepEntity runningStep(LocalDateTime updateTime) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(406L);
        step.setRunId(301L);
        step.setStepNo(6);
        step.setStepType(AgentStepType.REWRITE_RESUME.name());
        step.setStatus(AgentStepStatus.RUNNING.name());
        step.setAttemptCount(1);
        step.setExecutionToken("token-old");
        step.setUpdateTime(updateTime);
        return step;
    }

    private AgentStepEntity controlStep(
            AgentStepStatus status,
            int attemptCount,
            String token,
            LocalDateTime updateTime
    ) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(402L);
        step.setRunId(301L);
        step.setStepNo(2);
        step.setStepType(AgentStepType.PLAN.name());
        step.setStatus(status.name());
        step.setAttemptCount(attemptCount);
        step.setExecutionToken(token);
        step.setUpdateTime(updateTime);
        return step;
    }

    private AgentLeaseRecoveryService transactional(
            AgentLeaseRecoveryService target,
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
        return (AgentLeaseRecoveryService) proxy.getProxy();
    }
}
