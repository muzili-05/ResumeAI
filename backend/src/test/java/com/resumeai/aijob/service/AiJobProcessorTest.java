package com.resumeai.aijob.service;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.workflow.AgentWorkflowProcessor;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobType;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;

class AiJobProcessorTest {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";

    private AiJobMapper mapper;
    private AgentWorkflowProcessor workflowProcessor;
    private AgentRuntimeProperties properties;
    private AgentCheckpointService checkpointService;
    private AiJobProcessor processor;

    @BeforeEach
    void setUp() {
        mapper = mock(AiJobMapper.class);
        workflowProcessor = mock(AgentWorkflowProcessor.class);
        properties = new AgentRuntimeProperties();
        checkpointService = mock(AgentCheckpointService.class);
        processor = new AiJobProcessor(
                mapper,
                workflowProcessor,
                properties,
                checkpointService
        );
    }

    @Test
    void shouldDelegateClaimedJobToAgentWorkflow() {
        AiJobEntity entity = job();
        stubClaimedJob(entity);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.COMPLETED);

        verify(workflowProcessor).process(entity);
        verify(mapper, never()).markFailed(
                eq(88L), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldIgnoreJobThatAnotherWorkerAlreadyClaimed() {
        when(mapper.claim(eq(88L), anyString(), any())).thenReturn(0);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.ALREADY_CLAIMED);

        verify(mapper, never()).selectById(88L);
        verify(workflowProcessor, never()).process(any());
    }

    @Test
    void shouldLeavePendingJobUnclaimedWhenAgentExecutionIsDisabled() {
        properties.setEnabled(false);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.DISABLED);

        verify(mapper, never()).claim(any(), anyString(), any());
        verify(workflowProcessor, never()).process(any());
    }

    @Test
    void shouldPersistSafeFailureWhenWorkflowCannotBootstrap() {
        AiJobEntity entity = job();
        stubClaimedJob(entity);
        doThrow(new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, "运行模型初始化失败"))
                .when(workflowProcessor).process(entity);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.COMPLETED);

        verify(mapper).markFailed(
                eq(88L),
                eq(entity.getExecutionToken()),
                eq(ErrorCode.UPSTREAM_SERVICE_ERROR.name()),
                eq("运行模型初始化失败"),
                anyLong(),
                any()
        );
    }

    @Test
    void shouldRequeueJobAfterTransientDatabaseConflict() {
        AiJobEntity entity = job();
        stubClaimedJob(entity);
        when(mapper.deferAfterTransientFailure(
                eq(88L), anyString(), any()
        )).thenReturn(1);
        doThrow(new CannotAcquireLockException("deadlock"))
                .when(workflowProcessor).process(entity);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.DEFERRED);

        verify(mapper).deferAfterTransientFailure(
                eq(88L), eq(entity.getExecutionToken()), any()
        );
        verify(mapper, never()).markFailed(
                eq(88L),
                anyString(),
                any(),
                any(),
                anyLong(),
                any()
        );
    }

    @Test
    void shouldConvergeAnExistingAgentRunInsteadOfFailingOnlyTheJob() {
        AiJobEntity entity = job();
        stubClaimedJob(entity);
        doThrow(new IllegalStateException("active run invariant broken"))
                .when(workflowProcessor).process(entity);
        when(checkpointService.convergeUnexpectedFailure(
                eq(entity),
                eq(ErrorCode.INTERNAL_ERROR.name()),
                eq("active run invariant broken"),
                anyLong()
        )).thenReturn(true);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.COMPLETED);

        verify(checkpointService).convergeUnexpectedFailure(
                eq(entity),
                eq(ErrorCode.INTERNAL_ERROR.name()),
                eq("active run invariant broken"),
                anyLong()
        );
        verify(mapper, never()).markFailed(
                eq(88L), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldRequeueWhenAtomicFailureConvergenceCannotCommit() {
        AiJobEntity entity = job();
        stubClaimedJob(entity);
        when(mapper.deferAfterTransientFailure(
                eq(88L), anyString(), any()
        ))
                .thenReturn(1);
        doThrow(new IllegalStateException("workflow broken"))
                .when(workflowProcessor).process(entity);
        when(checkpointService.convergeUnexpectedFailure(
                eq(entity), any(), any(), anyLong()
        )).thenThrow(new IllegalStateException("convergence broken"));

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.DEFERRED);

        verify(mapper).deferAfterTransientFailure(
                eq(88L), eq(entity.getExecutionToken()), any()
        );
        verify(mapper, never()).markFailed(
                eq(88L), anyString(), any(), any(), anyLong(), any()
        );
    }

    @Test
    void shouldNotLetOldClaimDeferOrExecuteAJobClaimedByNewWorker() {
        AiJobEntity claimedByNewWorker = job();
        claimedByNewWorker.setExecutionToken("new-worker-token");
        when(mapper.claim(eq(88L), anyString(), any())).thenReturn(1);
        when(mapper.selectById(88L)).thenReturn(claimedByNewWorker);

        assertThat(processor.process(88L))
                .isEqualTo(AiJobProcessOutcome.ALREADY_CLAIMED);

        verify(workflowProcessor, never()).process(any());
        verify(mapper, never()).deferAfterTransientFailure(
                any(), anyString(), any()
        );
        verify(mapper, never()).markFailed(
                any(), anyString(), any(), any(), anyLong(), any()
        );
    }

    private void stubClaimedJob(AiJobEntity entity) {
        AtomicReference<String> claimedToken = new AtomicReference<>();
        when(mapper.claim(eq(88L), anyString(), any()))
                .thenAnswer(invocation -> {
                    claimedToken.set(invocation.getArgument(1));
                    return 1;
                });
        when(mapper.selectById(88L)).thenAnswer(invocation -> {
            entity.setExecutionToken(claimedToken.get());
            return entity;
        });
    }

    private AiJobEntity job() {
        AiJobEntity entity = new AiJobEntity();
        entity.setId(88L);
        entity.setOwnerUsername("alice");
        entity.setJobType(AiJobType.RESUME_OPTIMIZATION.name());
        entity.setResumeId(7L);
        entity.setJobDescription("Java 后端");
        entity.setExecutionToken(JOB_TOKEN);
        entity.setUpdateTime(LocalDateTime.now());
        return entity;
    }
}
