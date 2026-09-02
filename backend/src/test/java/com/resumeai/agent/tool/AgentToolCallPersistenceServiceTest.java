package com.resumeai.agent.tool;

import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.entity.ToolCallEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.mapper.ToolCallMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.agent.planning.PlanningToolPolicyCatalog;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentToolCallPersistenceServiceTest {
    private static final String TOKEN =
            "11111111-1111-1111-1111-111111111111";

    private AgentRunMapper runMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private ToolCallMapper toolCallMapper;
    private PlanningToolPolicyCatalog planningCatalog;
    private AgentToolCallPersistenceService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        toolCallMapper = mock(ToolCallMapper.class);
        planningCatalog = mock(PlanningToolPolicyCatalog.class);
        when(planningCatalog.registryHash()).thenReturn("f".repeat(64));
        when(toolCallMapper.currentDatabaseTime())
                .thenAnswer(invocation -> LocalDateTime.now());
        service = new AgentToolCallPersistenceService(
                runMapper,
                runPolicyMapper,
                stepPolicyMapper,
                toolCallMapper,
                new ObjectMapper(),
                planningCatalog
        );
    }

    @Test
    void shouldReserveBudgetAndInsertOnlyASafeRunningCall() {
        stubActiveLease();
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy());
        when(runPolicyMapper.reserveCallBudget(eq(301L), eq(0), any()))
                .thenReturn(1);
        doAnswer(invocation -> {
            ToolCallEntity entity = invocation.getArgument(0);
            entity.setId(801L);
            return 1;
        }).when(toolCallMapper).insert(any(ToolCallEntity.class));

        var lease = service.begin(beginCommand());

        assertThat(lease.callId()).isEqualTo(801L);
        assertThat(lease.created()).isTrue();
        ArgumentCaptor<ToolCallEntity> inserted =
                ArgumentCaptor.forClass(ToolCallEntity.class);
        verify(toolCallMapper).insert(inserted.capture());
        assertThat(inserted.getValue()).satisfies(call -> {
            assertThat(call.getRunId()).isEqualTo(301L);
            assertThat(call.getStepId()).isEqualTo(404L);
            assertThat(call.getStatus()).isEqualTo(ToolCallStatus.RUNNING.name());
            assertThat(call.getExecutionToken()).isEqualTo(TOKEN);
            assertThat(call.getInputHash()).isEqualTo("a".repeat(64));
            assertThat(call.getRequestSummaryJson())
                    .isEqualTo("{\"inputArtifactIds\":[501,502]}")
                    .doesNotContain("resume", "jobDescription", "token");
        });
    }

    @Test
    void shouldRejectRegistryDriftBeforeReservingAnyCallBudget() {
        stubActiveLease();
        AgentRunPolicyEntity frozen = runPolicy();
        frozen.setToolRegistryHash("e".repeat(64));
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(frozen);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("工具注册表");

        verify(runPolicyMapper, never()).reserveCallBudget(
                anyLong(), anyInt(), any()
        );
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldFreezeCallDeadlineToExistingAbsoluteStepLeaseWithoutResettingTimeout() {
        LocalDateTime stepLeaseDeadline = LocalDateTime.now().plusSeconds(30);
        AgentStepPolicyEntity stepPolicy = stepPolicy();
        stepPolicy.setLeaseExpiresTime(stepLeaseDeadline);
        AgentRunPolicyEntity runPolicy = runPolicy();
        runPolicy.setDeadlineAt(stepLeaseDeadline.plusMinutes(1));
        stubActiveLease(stepPolicy, runPolicy);
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);
        when(runPolicyMapper.reserveCallBudget(eq(301L), eq(0), any()))
                .thenReturn(1);
        doAnswer(invocation -> {
            ToolCallEntity entity = invocation.getArgument(0);
            entity.setId(801L);
            return 1;
        }).when(toolCallMapper).insert(any(ToolCallEntity.class));

        var lease = service.begin(beginCommand());

        assertThat(lease.deadlineAt()).isEqualTo(stepLeaseDeadline);
        ArgumentCaptor<ToolCallEntity> inserted =
                ArgumentCaptor.forClass(ToolCallEntity.class);
        verify(toolCallMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getDeadlineAt())
                .isEqualTo(stepLeaseDeadline);
    }

    @Test
    void shouldCapCallDeadlineAtEarlierRunDeadline() {
        LocalDateTime runDeadline = LocalDateTime.now().plusSeconds(20);
        AgentStepPolicyEntity stepPolicy = stepPolicy();
        stepPolicy.setLeaseExpiresTime(runDeadline.plusSeconds(20));
        AgentRunPolicyEntity runPolicy = runPolicy();
        runPolicy.setDeadlineAt(runDeadline);
        stubActiveLease(stepPolicy, runPolicy);
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);
        when(runPolicyMapper.reserveCallBudget(eq(301L), eq(0), any()))
                .thenReturn(1);
        doAnswer(invocation -> {
            ToolCallEntity entity = invocation.getArgument(0);
            entity.setId(801L);
            return 1;
        }).when(toolCallMapper).insert(any(ToolCallEntity.class));

        var lease = service.begin(beginCommand());

        assertThat(lease.deadlineAt()).isEqualTo(runDeadline);
    }

    @Test
    void shouldRejectExpiredAbsoluteStepLeaseWithoutReservingBudget() {
        AgentStepPolicyEntity expired = stepPolicy();
        expired.setLeaseExpiresTime(LocalDateTime.now().minusNanos(1));
        stubActiveLease(expired, runPolicy());
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("租约已到");

        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectMissingAbsoluteStepLeaseWithoutReservingBudget() {
        AgentStepPolicyEntity missingLease = stepPolicy();
        missingLease.setLeaseExpiresTime(null);
        stubActiveLease(missingLease, runPolicy());
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                );

        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldReturnAnExistingIdenticalLeaseWithoutChargingTwice() {
        stubActiveLease();
        ToolCallEntity existing = existingCall();
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(existing);

        var lease = service.begin(beginCommand());

        assertThat(lease.callId()).isEqualTo(801L);
        assertThat(lease.created()).isFalse();
        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectAnExistingPositionWithDifferentInputArtifacts() {
        stubActiveLease();
        ToolCallEntity existing = existingCall();
        existing.setRequestSummaryJson("{\"inputArtifactIds\":[501,503]}");
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(existing);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("不同");

        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectAnExpiredExistingRunningCall() {
        stubActiveLease();
        ToolCallEntity existing = existingCall();
        existing.setDeadlineAt(LocalDateTime.now().minusSeconds(1));
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(existing);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                );

        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldFenceTheStepAttemptTogetherWithTheExecutionToken() {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("令牌");

        verify(toolCallMapper).lockActiveStepLease(
                301L,
                404L,
                1,
                TOKEN
        );
        verifyNoInteractions(stepPolicyMapper, runPolicyMapper);
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectACrossRunOrMismatchedFrozenStepPolicy() {
        AgentRunEntity run = runningRun();
        AgentStepPolicyEntity policy = stepPolicy();
        policy.setRunId(999L);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(toolCallMapper.lockActiveStepLease(301L, 404L, 1, TOKEN))
                .thenReturn(404L);
        when(stepPolicyMapper.findByStepIdForUpdate(404L)).thenReturn(policy);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                );

        verifyNoInteractions(runPolicyMapper);
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectInputArtifactsOutsideTheAllowedRunDependencies() {
        stubActiveLease();
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);
        when(toolCallMapper.countAllowedInputArtifacts(
                301L,
                404L,
                List.of(501L, 502L)
        )).thenReturn(1);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("Artifact");

        verify(runPolicyMapper, never())
                .reserveCallBudget(any(), anyInt(), any());
        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldRejectWhenTheAtomicBudgetReservationLoses() {
        stubActiveLease();
        when(toolCallMapper.findAttemptForUpdate(404L, 1, 1))
                .thenReturn(null);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy());
        when(runPolicyMapper.reserveCallBudget(eq(301L), eq(0), any()))
                .thenReturn(0);

        assertThatThrownBy(() -> service.begin(beginCommand()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("预算");

        verify(toolCallMapper, never()).insert(any(ToolCallEntity.class));
    }

    @Test
    void shouldFenceSuccessAndAdvanceTraceRevisionInsideTheCallerTransaction() {
        when(toolCallMapper.markSucceededInCheckpoint(
                eq(801L),
                eq(301L),
                eq(404L),
                eq(TOKEN),
                eq("b".repeat(64)),
                eq(503L),
                eq("LOCAL"),
                eq(12L),
                any()
        )).thenReturn(1);
        when(runPolicyMapper.bumpTraceRevision(eq(301L), any()))
                .thenReturn(1);

        service.completeInCheckpoint(
                new AgentToolCallPersistenceService.SuccessCommand(
                        801L,
                        301L,
                        404L,
                        TOKEN,
                        "b".repeat(64),
                        503L,
                        "LOCAL",
                        12
                )
        );

        verify(runPolicyMapper).bumpTraceRevision(eq(301L), any());
    }

    @Test
    void shouldFailRunningCallWhenGenericCheckpointCommitFails() {
        when(toolCallMapper.failRunningAtCheckpoint(
                eq(301L),
                eq(404L),
                eq(TOKEN),
                eq(37L),
                any()
        )).thenReturn(1);
        when(runPolicyMapper.bumpTraceRevision(eq(301L), any()))
                .thenReturn(1);

        assertThat(service.failRunningAtCheckpoint(
                301L,
                404L,
                TOKEN,
                37
        )).isEqualTo(1);

        verify(toolCallMapper).failRunningAtCheckpoint(
                eq(301L),
                eq(404L),
                eq(TOKEN),
                eq(37L),
                any()
        );
        verify(runPolicyMapper).bumpTraceRevision(eq(301L), any());
    }

    @Test
    void shouldPersistOnlyASafeFailureCodeAndAdvanceRevision() {
        when(toolCallMapper.markFailedInExecution(
                eq(801L),
                eq(301L),
                eq(404L),
                eq(TOKEN),
                eq(ToolCallStatus.TIMED_OUT.name()),
                eq("TOOL_TIMEOUT"),
                eq(true),
                eq(5_000L),
                any()
        )).thenReturn(1);
        when(runPolicyMapper.bumpTraceRevision(eq(301L), any()))
                .thenReturn(1);

        service.failInExecution(
                new AgentToolCallPersistenceService.FailureCommand(
                        801L,
                        301L,
                        404L,
                        TOKEN,
                        ToolCallStatus.TIMED_OUT,
                        "TOOL_TIMEOUT",
                        true,
                        5_000
                )
        );

        verify(runPolicyMapper).bumpTraceRevision(eq(301L), any());
    }

    @Test
    void shouldDiscardASuccessFromAnExpiredExecutionToken() {
        when(toolCallMapper.markSucceededInCheckpoint(
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                anyLong(),
                any()
        )).thenReturn(0);

        assertThatThrownBy(() -> service.completeInCheckpoint(
                new AgentToolCallPersistenceService.SuccessCommand(
                        801L,
                        301L,
                        404L,
                        TOKEN,
                        "b".repeat(64),
                        503L,
                        null,
                        12
                )
        )).isInstanceOf(AgentExecutionSupersededException.class);

        verify(runPolicyMapper, never()).bumpTraceRevision(any(), any());
    }

    private void stubActiveLease() {
        stubActiveLease(stepPolicy(), runPolicy());
    }

    private void stubActiveLease(
            AgentStepPolicyEntity stepPolicy,
            AgentRunPolicyEntity runPolicy
    ) {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(toolCallMapper.lockActiveStepLease(301L, 404L, 1, TOKEN))
                .thenReturn(404L);
        when(stepPolicyMapper.findByStepIdForUpdate(404L))
                .thenReturn(stepPolicy);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy);
        when(toolCallMapper.countAllowedInputArtifacts(
                301L,
                404L,
                List.of(501L, 502L)
        )).thenReturn(2);
    }

    private AgentRunEntity runningRun() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        return run;
    }

    private AgentRunPolicyEntity runPolicy() {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlanStatus(AgentPlanStatus.ACCEPTED.name());
        policy.setToolRegistryHash("f".repeat(64));
        policy.setStepTimeoutMs(30_000L);
        policy.setStepMaxAttempts(2);
        policy.setDeadlineAt(LocalDateTime.now().plusMinutes(5));
        return policy;
    }

    private AgentStepPolicyEntity stepPolicy() {
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(404L);
        policy.setRunId(301L);
        policy.setToolName("gap-analyzer");
        policy.setToolVersion("1.0.0");
        policy.setInputSchema("career-agent.gap-analysis-input");
        policy.setOutputSchema("career-agent.gap-report");
        policy.setSchemaVersion("1.0.0");
        policy.setExecutionKind("DETERMINISTIC");
        policy.setTimeoutMs(5_000L);
        policy.setMaxAttempts(2);
        policy.setModelCallCost(0);
        policy.setLeaseExpiresTime(LocalDateTime.now().plusSeconds(30));
        return policy;
    }

    private ToolCallEntity existingCall() {
        ToolCallEntity call = new ToolCallEntity();
        call.setId(801L);
        call.setRunId(301L);
        call.setStepId(404L);
        call.setAttemptNo(1);
        call.setCallNo(1);
        call.setExecutionToken(TOKEN);
        call.setToolName("gap-analyzer");
        call.setToolVersion("1.0.0");
        call.setInputSchema("career-agent.gap-analysis-input");
        call.setOutputSchema("career-agent.gap-report");
        call.setSchemaVersion("1.0.0");
        call.setInputHash("a".repeat(64));
        call.setRequestSummaryJson("{\"inputArtifactIds\":[501,502]}");
        call.setStatus(ToolCallStatus.RUNNING.name());
        call.setModelCallCost(0);
        call.setDeadlineAt(LocalDateTime.now().plusSeconds(5));
        return call;
    }

    private AgentToolCallPersistenceService.BeginCommand beginCommand() {
        return new AgentToolCallPersistenceService.BeginCommand(
                301L,
                404L,
                1,
                1,
                TOKEN,
                "gap-analyzer",
                "1.0.0",
                "career-agent.gap-analysis-input",
                "career-agent.gap-report",
                "1.0.0",
                "a".repeat(64),
                List.of(501L, 502L),
                0
        );
    }
}
