package com.resumeai.agent.tool;

import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolRunner;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 工具执行器的预算前置、超时和幂等租约测试。 */
class AuditedAgentToolRunnerTest {
    private AgentToolRunner toolRunner;
    private AgentToolCallPersistenceService callPersistence;
    private AgentStepPolicyMapper stepPolicyMapper;
    private ExecutorService executor;
    private AgentTool<String, String> tool;
    private AgentToolRunner.PreparedInvocation<String, String> prepared;
    private AuditedAgentToolRunner service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        toolRunner = mock(AgentToolRunner.class);
        callPersistence = mock(AgentToolCallPersistenceService.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        executor = mock(ExecutorService.class);
        tool = mock(AgentTool.class);
        AgentToolContext context = context();
        prepared = new AgentToolRunner.PreparedInvocation<>(
                tool,
                context,
                "input",
                List.of(501L),
                "a".repeat(64),
                "rv_" + "b".repeat(64),
                "jdv_" + "c".repeat(64)
        );
        when(tool.contract()).thenReturn(AgentToolContracts.JD_ANALYZER);
        when(stepPolicyMapper.findByStepId(403L)).thenReturn(policy());
        service = new AuditedAgentToolRunner(
                toolRunner,
                callPersistence,
                stepPolicyMapper,
                executor
        );
    }

    @Test
    void shouldUsePersistedStepPolicyInsteadOfCurrentRuntimeCatalog()
            throws Exception {
        stubPreparedAndLease(true, LocalDateTime.now().plusSeconds(1));
        @SuppressWarnings("unchecked")
        Future<ToolArtifactEnvelope<String>> future = mock(Future.class);
        when(executor.submit(any(Callable.class))).thenReturn(future);
        when(future.get(anyLong(), eq(TimeUnit.MILLISECONDS)))
                .thenReturn(mock(ToolArtifactEnvelope.class));

        AuditedAgentToolRunner.AuditedToolResult<String> result = run("input");

        assertThat(result.resultSource()).isEqualTo("DETERMINISTIC");
        verify(stepPolicyMapper).findByStepId(403L);
    }

    @Test
    void shouldRejectToolThatDiffersFromPersistedStepPolicy() {
        AgentStepPolicyEntity policy = policy();
        policy.setToolVersion("different-version");
        when(stepPolicyMapper.findByStepId(403L)).thenReturn(policy);

        assertThatThrownBy(() -> run("input"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已冻结计划节点");

        verifyNoInteractions(callPersistence, executor);
    }

    @Test
    void shouldValidateAndHashInputBeforeReservingAnyCallBudget() {
        when(toolRunner.prepare(
                eq(tool),
                any(),
                eq("invalid"),
                eq(List.of(501L)),
                any(),
                any()
        )).thenThrow(new AgentToolSchemaValidationException("invalid"));

        assertThatThrownBy(() -> run("invalid"))
                .isInstanceOf(AgentToolSchemaValidationException.class);

        verifyNoInteractions(callPersistence, executor);
    }

    @Test
    void shouldTimeoutAndCancelSubmittedToolAtPersistedDeadline()
            throws Exception {
        @SuppressWarnings("unchecked")
        Future<ToolArtifactEnvelope<String>> future = mock(Future.class);
        stubPreparedAndLease(true, LocalDateTime.now().plusSeconds(1));
        when(executor.submit(any(Callable.class))).thenReturn(future);
        when(future.get(anyLong(), eq(TimeUnit.MILLISECONDS)))
                .thenThrow(new TimeoutException("deadline"));

        assertThatThrownBy(() -> run("input"))
                .isInstanceOfSatisfying(
                        AgentToolExecutionException.class,
                        failure -> {
                            assertThat(failure.toolCallId()).isEqualTo(901L);
                            assertThat(failure.callStatus())
                                    .isEqualTo(ToolCallStatus.TIMED_OUT);
                            assertThat(failure.safeErrorCode())
                                    .isEqualTo("TOOL_TIMEOUT");
                            assertThat(failure.retryable()).isTrue();
                        }
                );

        verify(future).cancel(true);
    }

    @Test
    void shouldReturnRetryableFailureWhenExecutorRejectsAfterBudgetLease() {
        stubPreparedAndLease(true, LocalDateTime.now().plusSeconds(1));
        when(executor.submit(any(Callable.class)))
                .thenThrow(new RejectedExecutionException("saturated"));

        assertThatThrownBy(() -> run("input"))
                .isInstanceOfSatisfying(
                        AgentToolExecutionException.class,
                        failure -> {
                            assertThat(failure.toolCallId()).isEqualTo(901L);
                            assertThat(failure.callStatus())
                                    .isEqualTo(ToolCallStatus.FAILED);
                            assertThat(failure.safeErrorCode())
                                    .isEqualTo("TOOL_EXECUTOR_SATURATED");
                            assertThat(failure.retryable()).isTrue();
                        }
                );

        verify(callPersistence).begin(any());
    }

    @Test
    void shouldNeverExecuteAgainWhenTheSameCallLeaseAlreadyExists() {
        stubPreparedAndLease(false, LocalDateTime.now().plusSeconds(1));

        assertThatThrownBy(() -> run("input"))
                .isInstanceOf(AgentExecutionSupersededException.class)
                .hasMessageContaining("在途记录");

        verify(executor, never()).submit(any(Callable.class));
        verify(toolRunner, never()).execute(any());
    }

    @Test
    void shouldReturnEnvelopeAndAuditMetadataOnSuccess() throws Exception {
        ToolArtifactEnvelope<String> envelope = new ToolArtifactEnvelope<>(
                AgentToolContracts.JD_ANALYZER.toolName(),
                AgentToolContracts.JD_ANALYZER.toolVersion(),
                AgentToolContracts.JD_ANALYZER.inputSchema(),
                AgentToolContracts.JD_ANALYZER.outputSchema(),
                AgentToolContracts.JD_ANALYZER.schemaVersion(),
                List.of(501L),
                "a".repeat(64),
                "rv_" + "b".repeat(64),
                "jdv_" + "c".repeat(64),
                "output"
        );
        @SuppressWarnings("unchecked")
        Future<ToolArtifactEnvelope<String>> future = mock(Future.class);
        stubPreparedAndLease(true, LocalDateTime.now().plusSeconds(1));
        when(executor.submit(any(Callable.class))).thenReturn(future);
        when(future.get(anyLong(), eq(TimeUnit.MILLISECONDS)))
                .thenReturn(envelope);

        AuditedAgentToolRunner.AuditedToolResult<String> result = run("input");

        assertThat(result.envelope()).isSameAs(envelope);
        assertThat(result.toolCallId()).isEqualTo(901L);
        assertThat(result.resultSource()).isEqualTo("DETERMINISTIC");
        assertThat(result.latencyMs()).isNotNegative();
    }

    private void stubPreparedAndLease(
            boolean created,
            LocalDateTime deadlineAt
    ) {
        when(toolRunner.prepare(
                eq(tool),
                any(),
                eq("input"),
                eq(List.of(501L)),
                any(),
                any()
        )).thenReturn(prepared);
        when(callPersistence.begin(any())).thenReturn(
                new AgentToolCallPersistenceService.ToolCallLease(
                        901L,
                        created,
                        deadlineAt
                )
        );
    }

    private AuditedAgentToolRunner.AuditedToolResult<String> run(String input) {
        return service.run(
                run(),
                claimedStep(),
                "token-1",
                tool,
                context(),
                input,
                List.of(501L),
                "rv_" + "b".repeat(64),
                "jdv_" + "c".repeat(64)
        );
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        return run;
    }

    private AgentStepEntity claimedStep() {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(403L);
        step.setRunId(301L);
        step.setStepNo(3);
        step.setStepType(AgentStepType.ANALYZE_JD.name());
        step.setStatus(AgentStepStatus.RUNNING.name());
        step.setAttemptCount(1);
        step.setExecutionToken("token-1");
        return step;
    }

    private AgentToolContext context() {
        return new AgentToolContext(301L, 403L, "alice", 7L);
    }

    private AgentStepPolicyEntity policy() {
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(403L);
        policy.setRunId(301L);
        policy.setToolName(AgentToolContracts.JD_ANALYZER.toolName());
        policy.setToolVersion(AgentToolContracts.JD_ANALYZER.toolVersion());
        policy.setInputSchema(AgentToolContracts.JD_ANALYZER.inputSchema());
        policy.setOutputSchema(AgentToolContracts.JD_ANALYZER.outputSchema());
        policy.setSchemaVersion(AgentToolContracts.JD_ANALYZER.schemaVersion());
        policy.setModelCallCost(0);
        return policy;
    }
}
