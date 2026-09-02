package com.resumeai.agent.service.workflow;

import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.runtime.lease.AgentStepLeaseService;
import com.resumeai.agent.service.runtime.recovery.AgentLeaseRecoveryService;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 固定工作流驱动器的成功、失败、取消和检查点恢复测试。 */
class AgentWorkflowProcessorTest {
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
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        );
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
    void shouldStartCreatedRunAndCommitAllSevenStepsInOrder() {
        AiJobEntity job = job();
        AgentRunEntity created = run(AgentRunStatus.CREATED, 0);
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 0);
        List<AgentStepEntity> steps = allSteps();
        AgentStepOutput output = mock(AgentStepOutput.class);
        when(runService.ensureCreated(job)).thenReturn(created);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(
                steps.get(0),
                steps.get(1),
                steps.get(2),
                steps.get(3),
                steps.get(4),
                steps.get(5),
                steps.get(6)
        );
        for (AgentStepEntity step : steps) {
            stubClaim(job, step);
        }
        when(stepExecutor.execute(eq(job), eq(running), any())).thenReturn(output);

        processor.process(job);

        verify(runMapper).start(eq(301L), any());
        verify(stepExecutor, times(7)).execute(eq(job), eq(running), any());
        verify(checkpointService, times(7)).complete(
                eq(job),
                eq(running),
                any(),
                anyString(),
                eq(output),
                anyLong(),
                anyLong()
        );

        InOrder order = inOrder(stepExecutor, checkpointService);
        for (AgentStepEntity step : steps) {
            order.verify(stepExecutor).execute(job, running, step);
            order.verify(checkpointService).complete(
                    eq(job),
                    eq(running),
                    eq(step),
                    anyString(),
                    eq(output),
                    anyLong(),
                    anyLong()
            );
        }

        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(leaseService, times(7)).claim(
                eq(88L),
                eq(JOB_TOKEN),
                eq(301L),
                anyLong(),
                tokens.capture(),
                any()
        );
        assertThat(tokens.getAllValues()).allSatisfy(token ->
                assertThat(token).matches(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
                ));
        assertThat(new HashSet<>(tokens.getAllValues())).hasSize(7);
    }

    @Test
    void shouldResumeFromFirstPendingStepWithoutReexecutingSuccessfulCheckpoints() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 3);
        AgentStepEntity step4 = step(4);
        AgentStepEntity step5 = step(5);
        AgentStepEntity step6 = step(6);
        AgentStepEntity step7 = step(7);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(
                step4,
                step5,
                step6,
                step7,
                (AgentStepEntity) null
        );
        stubClaim(job, step4);
        stubClaim(job, step5);
        stubClaim(job, step6);
        stubClaim(job, step7);
        when(stepExecutor.execute(any(), any(), any()))
                .thenReturn(mock(AgentStepOutput.class));

        processor.process(job);

        verify(runMapper, never()).start(any(), any());
        verify(stepExecutor, times(4)).execute(eq(job), eq(running), any());
        verify(stepExecutor, never()).execute(eq(job), eq(running), eq(step(1)));
        ArgumentCaptor<AgentStepEntity> executed =
                ArgumentCaptor.forClass(AgentStepEntity.class);
        verify(stepExecutor, times(4)).execute(eq(job), eq(running), executed.capture());
        assertThat(executed.getAllValues())
                .extracting(AgentStepEntity::getStepNo)
                .containsExactly(4, 5, 6, 7);
    }

    @Test
    void shouldRecoverOnlyStepsOlderThanConfiguredLeaseThreshold() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 2);
        properties.setStaleAfterMs(1_500);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(null);

        processor.process(job);

        ArgumentCaptor<LocalDateTime> cutoff =
                ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> recoveryTime =
                ArgumentCaptor.forClass(LocalDateTime.class);
        verify(stepMapper).recoverStale(
                eq(301L),
                cutoff.capture(),
                recoveryTime.capture()
        );
        assertThat(Duration.between(cutoff.getValue(), recoveryTime.getValue()).toMillis())
                .isEqualTo(1_500);
        verify(stepExecutor, never()).execute(any(), any(), any());
    }

    @Test
    void shouldStopWithoutClaimingStepWhenRunWasCancelled() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 2);
        AgentRunEntity cancelled = run(AgentRunStatus.CANCELLED, 2);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(cancelled);

        processor.process(job);

        verify(stepMapper, never()).findNextExecutable(any());
        verify(leaseService, never()).claim(
                any(), anyString(), any(), any(), anyString(), any()
        );
        verify(stepExecutor, never()).execute(any(), any(), any());
    }

    @Test
    void shouldPersistBusinessFailureAgainstStepRunAndJob() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 3);
        AgentStepEntity step = step(4);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(step);
        stubClaim(job, step);
        when(stepExecutor.execute(job, running, step)).thenThrow(
                new BusinessException(
                        ErrorCode.UPSTREAM_SERVICE_ERROR,
                        "模型暂不可用"
                )
        );

        processor.process(job);

        verify(checkpointService).fail(
                eq(job),
                eq(301L),
                eq(404L),
                anyString(),
                eq(ErrorCode.UPSTREAM_SERVICE_ERROR.name()),
                eq("模型暂不可用"),
                anyLong(),
                anyLong()
        );
        verify(checkpointService, never()).complete(
                any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldUseSafeBoundedMessageForUnexpectedFailure() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 3);
        AgentStepEntity step = step(4);
        String unsafeMessage = "x".repeat(600);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(step);
        stubClaim(job, step);
        when(stepExecutor.execute(job, running, step))
                .thenThrow(new IllegalStateException(unsafeMessage));

        processor.process(job);

        ArgumentCaptor<String> safeMessage = ArgumentCaptor.forClass(String.class);
        verify(checkpointService).fail(
                eq(job),
                eq(301L),
                eq(404L),
                anyString(),
                eq(ErrorCode.INTERNAL_ERROR.name()),
                safeMessage.capture(),
                anyLong(),
                anyLong()
        );
        assertThat(safeMessage.getValue()).hasSize(500);
    }

    @Test
    void shouldDiscardLateSuccessfulResultWithoutConvertingItToFailure() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 3);
        AgentStepEntity step = step(4);
        AgentStepOutput output = mock(AgentStepOutput.class);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(step);
        stubClaim(job, step);
        when(stepExecutor.execute(job, running, step)).thenReturn(output);
        doThrow(new AgentExecutionSupersededException("旧令牌"))
                .when(checkpointService)
                .complete(
                        eq(job),
                        eq(running),
                        eq(step),
                        anyString(),
                        eq(output),
                        anyLong(),
                        anyLong()
                );

        processor.process(job);

        verify(checkpointService, never()).fail(
                any(), any(), any(), any(), any(), any(), anyLong(), anyLong()
        );
    }

    @Test
    void shouldIgnoreFailurePersistenceWhenCancellationAlreadyWon() {
        AiJobEntity job = job();
        AgentRunEntity running = run(AgentRunStatus.RUNNING, 3);
        AgentStepEntity step = step(4);
        when(runService.ensureCreated(job)).thenReturn(running);
        when(runMapper.selectById(301L)).thenReturn(running);
        when(stepMapper.findNextExecutable(301L)).thenReturn(step);
        stubClaim(job, step);
        when(stepExecutor.execute(job, running, step))
                .thenThrow(new IllegalStateException("执行失败"));
        doThrow(new AgentExecutionSupersededException("已取消"))
                .when(checkpointService)
                .fail(
                        eq(job),
                        eq(301L),
                        eq(404L),
                        anyString(),
                        eq(ErrorCode.INTERNAL_ERROR.name()),
                        eq("执行失败"),
                        anyLong(),
                        anyLong()
                );

        processor.process(job);

        verify(checkpointService).fail(
                eq(job),
                eq(301L),
                eq(404L),
                anyString(),
                eq(ErrorCode.INTERNAL_ERROR.name()),
                eq("执行失败"),
                anyLong(),
                anyLong()
        );
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setExecutionToken(JOB_TOKEN);
        return job;
    }

    private AgentRunEntity run(AgentRunStatus status, int checkpoint) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setStatus(status.name());
        run.setWorkflowVersion(AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION);
        run.setCheckpointStepNo(checkpoint);
        run.setTotalSteps(7);
        return run;
    }

    private void stubClaim(
            AiJobEntity job,
            AgentStepEntity step
    ) {
        when(leaseService.claim(
                eq(job.getId()),
                eq(job.getExecutionToken()),
                eq(301L),
                eq(step.getId()),
                anyString(),
                any()
        )).thenReturn(step);
    }

    private List<AgentStepEntity> allSteps() {
        return List.of(step(1), step(2), step(3), step(4), step(5), step(6), step(7));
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
        step.setStatus(AgentStepStatus.PENDING.name());
        return step;
    }
}
