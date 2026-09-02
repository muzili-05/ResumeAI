package com.resumeai.agent.service.workflow;

import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.runtime.lease.AgentStepLeaseService;
import com.resumeai.agent.service.runtime.recovery.AgentLeaseRecoveryService;
import com.resumeai.agent.tool.AgentToolExecutionException;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.aijob.entity.AiJobEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A3 驱动器必须走租约服务，并把数据库瞬时异常交还外层重排。 */
class AgentWorkflowProcessorA3Test {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";

    private AgentRunService runService;
    private AgentRunMapper runMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepMapper stepMapper;
    private FixedAgentStepExecutor stepExecutor;
    private AgentCheckpointService checkpointService;
    private AgentStepLeaseService leaseService;
    private AgentLeaseRecoveryService leaseRecoveryService;
    private AgentRuntimeProperties properties;
    private AgentWorkflowProcessor processor;

    @BeforeEach
    void setUp() {
        runService = mock(AgentRunService.class);
        runMapper = mock(AgentRunMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        stepExecutor = mock(FixedAgentStepExecutor.class);
        checkpointService = mock(AgentCheckpointService.class);
        leaseService = mock(AgentStepLeaseService.class);
        leaseRecoveryService = mock(AgentLeaseRecoveryService.class);
        properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        properties.setRetryInitialBackoffMs(1);
        properties.setRetryMaxBackoffMs(2);
        when(stepMapper.findRunningLeaseDelayMs(anyLong())).thenReturn(null);
        processor = new AgentWorkflowProcessor(
                runService,
                runMapper,
                runPolicyMapper,
                stepMapper,
                stepExecutor,
                checkpointService,
                leaseService,
                leaseRecoveryService,
                new FixedAgentWorkflowDefinition(properties),
                properties
        );
    }

    @Test
    void shouldDispatchControlledStepThroughA3LeaseAndTokenAwareExecutor() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        AgentStepOutput output = mock(AgentStepOutput.class);
        stubRun(job, run, pending);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);

        processor.process(job);

        verify(leaseRecoveryService).recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        );
        verify(stepMapper, never()).recoverStale(any(), any(), any());
        verify(stepMapper, never()).claim(any(), any(), any());
        verify(stepExecutor).execute(
                eq(job),
                eq(run),
                eq(claimed),
                eq(claimed.getExecutionToken())
        );
        verify(stepExecutor, never()).execute(any(), any(), any());
        verify(checkpointService).complete(
                eq(job),
                eq(run),
                eq(claimed),
                eq(claimed.getExecutionToken()),
                eq(output),
                anyLong(),
                anyLong()
        );
    }

    @Test
    void shouldStopProcessingAfterV4StepAtomicallyEntersHumanWaiting() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        run.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        run.setCheckpointStepNo(6);
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        pending.setId(407L);
        pending.setStepNo(7);
        pending.setStepType(AgentStepType.FACT_CHECK.name());
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setId(407L);
        claimed.setStepNo(7);
        claimed.setStepType(AgentStepType.FACT_CHECK.name());
        claimed.setAttemptCount(1);
        AgentStepOutput output = mock(AgentStepOutput.class);
        when(output.waitingHuman()).thenReturn(true);
        stubRun(job, run, pending);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(407L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);
        when(checkpointService.waitForHuman(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong()
        )).thenReturn(2);

        processor.process(job);

        verify(checkpointService).waitForHuman(
                eq(job),
                eq(run),
                eq(claimed),
                eq(claimed.getExecutionToken()),
                eq(output),
                anyLong()
        );
        verify(checkpointService, never()).complete(
                any(),
                any(),
                any(),
                anyString(),
                any(),
                anyLong(),
                anyLong()
        );
        verify(stepMapper, times(1)).findNextExecutable(301L);
    }

    @Test
    void shouldTerminateExpiredControlledRunBeforeLookingUpOrExecutingStep() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        when(runService.ensureCreated(job)).thenReturn(run);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(0);
        when(checkpointService.expireControlledRunIfNeeded(
                eq(job),
                eq(301L),
                anyLong()
        )).thenReturn(true);

        processor.process(job);

        verify(checkpointService).expireControlledRunIfNeeded(
                eq(job),
                eq(301L),
                anyLong()
        );
        verify(runMapper, never()).selectById(any());
        verify(runPolicyMapper, never()).findByRunId(any());
        verify(stepMapper, never()).findNextExecutable(any());
        verify(leaseService, never()).claim(
                any(), anyString(), any(), any(), anyString(), any()
        );
        verify(stepExecutor, never()).execute(any(), any(), any(), any());
        verify(stepExecutor, never()).execute(any(), any(), any());
        verify(checkpointService, never()).complete(
                any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldWaitForShortDatabaseRetryDelayAndContinueProcessing() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(2);
        AgentStepOutput output = mock(AgentStepOutput.class);
        stubRun(job, run, pending);
        when(stepMapper.findNextExecutable(301L))
                .thenReturn(
                        null,
                        pending,
                        (AgentStepEntity) null
                );
        when(stepMapper.findPendingRetryDelayMs(301L))
                .thenReturn(0L, (Long) null);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);

        processor.process(job);

        verify(stepMapper, times(3)).findNextExecutable(301L);
        verify(stepMapper, times(2)).findPendingRetryDelayMs(301L);
        verify(stepExecutor).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService).complete(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );
    }

    @Test
    void shouldExitWhenDatabaseRetryDelayExceedsBoundedWait() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        stubRun(job, run, step(AgentStepStatus.PENDING));
        when(stepMapper.findNextExecutable(301L)).thenReturn(null);
        long excessiveDelay = properties.getRetryMaxBackoffMs() + 1_001;
        when(stepMapper.findPendingRetryDelayMs(301L))
                .thenReturn(excessiveDelay);

        processor.process(job);

        verify(stepMapper).findNextExecutable(301L);
        verify(stepMapper).findPendingRetryDelayMs(301L);
        verify(leaseService, never()).claim(
                any(), anyString(), any(), any(), anyString(), any()
        );
        verify(stepExecutor, never()).execute(any(), any(), any(), any());
        verify(checkpointService, never()).complete(
                any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldNotChargeIdleRetryWaitAgainstFrozenAttemptCapacity() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setMaxToolCalls(7);
        policy.setStepMaxAttempts(2);
        policy.setStepTimeoutMs(45_000L);
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(2);
        AgentStepOutput output = mock(AgentStepOutput.class);
        AtomicInteger nextQuery = new AtomicInteger();
        AtomicInteger runQuery = new AtomicInteger();
        AgentRunEntity terminal = run();
        terminal.setStatus(AgentRunStatus.SUCCEEDED.name());
        when(runService.ensureCreated(job)).thenReturn(run);
        when(runPolicyMapper.findByRunId(301L)).thenReturn(policy);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(0);
        when(runMapper.selectById(301L)).thenAnswer(invocation ->
                runQuery.getAndIncrement() < 10 ? run : terminal
        );
        when(stepMapper.findNextExecutable(301L)).thenAnswer(invocation ->
                nextQuery.getAndIncrement() == 4 ? null : pending
        );
        when(stepMapper.findPendingRetryDelayMs(301L)).thenReturn(0L);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);

        processor.process(job);

        verify(stepMapper, times(10)).findNextExecutable(301L);
        verify(runMapper, times(11)).selectById(301L);
        verify(stepMapper).findPendingRetryDelayMs(301L);
        verify(stepExecutor, times(9)).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService, times(9)).complete(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );
    }

    @Test
    void shouldBoundedlyWaitForRunningBusinessLeaseThenRecoverAndContinue() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(2);
        AgentStepOutput output = mock(AgentStepOutput.class);
        stubRun(job, run, pending);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        ))
                .thenReturn(0, 1);
        when(stepMapper.findNextExecutable(301L))
                .thenReturn(
                        pending,
                        (AgentStepEntity) null
                );
        when(stepMapper.findPendingRetryDelayMs(301L)).thenReturn(null);
        when(stepMapper.findRunningLeaseDelayMs(301L))
                .thenReturn(0L, (Long) null);
        LocalDateTime databaseNow = LocalDateTime.now();
        when(stepMapper.currentDatabaseTime()).thenReturn(databaseNow);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);

        processor.process(job);

        verify(stepMapper).currentDatabaseTime();
        verify(leaseRecoveryService, times(2)).recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        );
        verify(stepExecutor).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService).complete(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );
    }

    @Test
    void shouldExitWhenRunningLeaseWaitExceedsFrozenStepTimeout() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setMaxToolCalls(7);
        policy.setStepMaxAttempts(2);
        policy.setStepTimeoutMs(1_000L);
        when(runService.ensureCreated(job)).thenReturn(run);
        when(runPolicyMapper.findByRunId(301L)).thenReturn(policy);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(0);
        when(runMapper.selectById(301L)).thenReturn(run);
        when(stepMapper.findNextExecutable(301L)).thenReturn(null);
        when(stepMapper.findPendingRetryDelayMs(301L)).thenReturn(null);
        when(stepMapper.findRunningLeaseDelayMs(301L)).thenReturn(2_001L);

        processor.process(job);

        verify(stepMapper).findRunningLeaseDelayMs(301L);
        verify(leaseRecoveryService).recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        );
        verify(stepMapper, never()).currentDatabaseTime();
        verify(leaseService, never()).claim(
                any(), anyString(), any(), any(), anyString(), any()
        );
        verify(stepExecutor, never()).execute(any(), any(), any(), any());
    }

    @Test
    void shouldRecoverSupersededCheckpointLeaseAndContinueWithoutRunningLeak() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        AgentStepOutput output = mock(AgentStepOutput.class);
        stubRun(job, run, pending);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        ))
                .thenReturn(0, 1);
        when(stepMapper.findNextExecutable(301L))
                .thenReturn(
                        pending,
                        pending,
                        (AgentStepEntity) null
                );
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);
        org.mockito.Mockito.doThrow(
                new AgentExecutionSupersededException("step lease expired")
        ).doNothing().when(checkpointService).complete(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );

        processor.process(job);

        verify(leaseRecoveryService, times(2)).recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        );
        verify(stepExecutor, times(2)).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService, times(2)).complete(
                eq(job),
                eq(run),
                eq(claimed),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );
        verify(checkpointService, never()).fail(
                any(), any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldPropagateOnlyAfterThreeTransientDatabaseFailures() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        claimed.setExecutionToken("token-1");
        stubRun(job, run, pending);
        when(leaseService.claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        )).thenReturn(claimed);
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenThrow(new TransientDataAccessResourceException(
                "temporary database outage"
        ));

        assertThatThrownBy(() -> processor.process(job))
                .isInstanceOf(TransientDataAccessResourceException.class)
                .hasMessageContaining("temporary database outage");

        verify(stepExecutor, times(3)).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService, never()).fail(
                any(), any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
        verify(checkpointService, never()).complete(
                any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldRetryTransientCheckpointWithSameExecutionToken() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        AgentStepOutput output = mock(AgentStepOutput.class);
        stubRun(job, run, pending);
        doAnswer(invocation -> {
            claimed.setExecutionToken(invocation.getArgument(4));
            return claimed;
        }).when(leaseService).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        );
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenReturn(output);
        doThrow(new TransientDataAccessResourceException("deadlock"))
                .doNothing()
                .when(checkpointService).complete(
                        eq(job),
                        eq(run),
                        eq(claimed),
                        anyString(),
                        eq(output),
                        anyLong(),
                        anyLong()
                );

        processor.process(job);

        verify(stepExecutor).execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        );
        verify(checkpointService, times(2)).complete(
                eq(job),
                eq(run),
                eq(claimed),
                eq(claimed.getExecutionToken()),
                eq(output),
                anyLong(),
                anyLong()
        );
    }

    @Test
    void shouldDiscardToolFailureWhenLeaseWasSupersededBeforeFailureCheckpoint() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        claimed.setExecutionToken("old-token");
        AgentToolExecutionException toolFailure =
                new AgentToolExecutionException(
                        901L,
                        ToolCallStatus.TIMED_OUT,
                        "TOOL_TIMEOUT",
                        true,
                        25,
                        new IllegalStateException("redacted")
                );
        stubRun(job, run, pending);
        when(leaseService.claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                eq(406L),
                anyString(),
                any()
        )).thenReturn(claimed);
        when(stepExecutor.execute(
                eq(job),
                eq(run),
                eq(claimed),
                anyString()
        )).thenThrow(toolFailure);
        when(checkpointService.failTool(
                eq(job),
                eq(301L),
                eq(406L),
                anyString(),
                eq(toolFailure),
                anyLong()
        )).thenThrow(new AgentExecutionSupersededException(
                "lease replaced by newer execution"
        ));

        assertDoesNotThrow(() -> processor.process(job));

        verify(checkpointService, never()).fail(
                any(), any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
        verify(checkpointService, never()).complete(
                any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldConvergeANonTransientClaimFailureInsteadOfFailingOnlyTheJob() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        stubRun(job, run, pending);
        when(leaseService.claim(
                eq(88L), eq(JOB_TOKEN), eq(301L), eq(406L),
                anyString(), any()
        )).thenThrow(new IllegalStateException("frozen policy missing"));

        assertDoesNotThrow(() -> processor.process(job));

        verify(checkpointService).failBeforeExecution(
                eq(job),
                eq(301L),
                eq(406L),
                anyString(),
                eq(0),
                eq("INTERNAL_ERROR"),
                eq("Agent 步骤执行失败，详情已按安全错误码记录"),
                anyLong()
        );
        verify(stepExecutor, never()).execute(any(), any(), any(), any());
    }

    @Test
    void shouldConvergeWhenPersistingAToolFailureItselfFails() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentStepEntity pending = step(AgentStepStatus.PENDING);
        AgentStepEntity claimed = step(AgentStepStatus.RUNNING);
        claimed.setAttemptCount(1);
        claimed.setExecutionToken("tool-token");
        AgentToolExecutionException toolFailure =
                new AgentToolExecutionException(
                        901L,
                        ToolCallStatus.FAILED,
                        "TOOL_FAILURE",
                        true,
                        10,
                        new IllegalStateException("redacted")
                );
        stubRun(job, run, pending);
        when(leaseService.claim(
                eq(88L), eq(JOB_TOKEN), eq(301L), eq(406L),
                anyString(), any()
        )).thenReturn(claimed);
        when(stepExecutor.execute(
                eq(job), eq(run), eq(claimed), anyString()
        )).thenThrow(toolFailure);
        when(checkpointService.failTool(
                eq(job),
                eq(301L),
                eq(406L),
                anyString(),
                eq(toolFailure),
                anyLong()
        )).thenThrow(new IllegalStateException("failure checkpoint broken"));

        assertDoesNotThrow(() -> processor.process(job));

        verify(checkpointService).fail(
                eq(job),
                eq(301L),
                eq(406L),
                anyString(),
                eq("INTERNAL_ERROR"),
                eq("Agent 步骤执行失败，详情已按安全错误码记录"),
                anyLong(),
                anyLong()
        );
    }

    private void stubRun(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity pending
    ) {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setMaxToolCalls(8);
        policy.setStepMaxAttempts(2);
        policy.setStepTimeoutMs(45_000L);
        when(runService.ensureCreated(job)).thenReturn(run);
        when(runPolicyMapper.findByRunId(301L)).thenReturn(policy);
        when(leaseRecoveryService.recover(
                eq(301L), eq(88L), eq(JOB_TOKEN), any()
        )).thenReturn(0);
        when(runMapper.selectById(301L)).thenReturn(run);
        when(stepMapper.findNextExecutable(301L))
                .thenReturn(pending, (AgentStepEntity) null);
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setExecutionToken(JOB_TOKEN);
        return job;
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        run.setCheckpointStepNo(5);
        run.setTotalSteps(8);
        return run;
    }

    private AgentStepEntity step(AgentStepStatus status) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(406L);
        step.setRunId(301L);
        step.setStepNo(6);
        step.setStepType(AgentStepType.REWRITE_RESUME.name());
        step.setStatus(status.name());
        step.setAttemptCount(0);
        return step;
    }
}
