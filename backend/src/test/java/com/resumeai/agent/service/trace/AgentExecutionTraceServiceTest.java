package com.resumeai.agent.service.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepDependencyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.entity.ToolCallEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepDependencyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.mapper.ToolCallMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentExecutionTraceServiceTest {
    private AgentRunMapper runMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepMapper stepMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentStepDependencyMapper dependencyMapper;
    private ToolCallMapper toolCallMapper;
    private AgentExecutionTraceService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        dependencyMapper = mock(AgentStepDependencyMapper.class);
        toolCallMapper = mock(ToolCallMapper.class);
        service = new AgentExecutionTraceService(
                runMapper,
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper,
                dependencyMapper,
                toolCallMapper,
                new ObjectMapper().findAndRegisterModules()
        );
    }

    @Test
    void shouldProjectOnlyTheFrozenSafeTraceFields() {
        LocalDateTime started = LocalDateTime.of(2026, 7, 29, 10, 0);
        AgentRunEntity run = run();
        AgentRunPolicyEntity policy = runPolicy(started.plusMinutes(10));
        AgentStepEntity step3 = step(403L, 3, "ANALYZE_JD");
        AgentStepEntity step4 = step(404L, 4, "ANALYZE_GAP");
        AgentStepPolicyEntity node3 = node(403L, "node-jd", "JD_PROFILE");
        AgentStepPolicyEntity node4 = node(404L, "node-gap", "GAP_ANALYSIS");
        AgentStepDependencyEntity dependency = new AgentStepDependencyEntity();
        dependency.setRunId(301L);
        dependency.setStepId(404L);
        dependency.setDependsOnStepId(403L);
        ToolCallEntity call = call(started);

        when(runMapper.findOwned(301L, "alice")).thenReturn(run);
        when(runPolicyMapper.findByRunId(301L)).thenReturn(policy);
        when(stepMapper.findByRunId(301L)).thenReturn(List.of(step3, step4));
        when(stepPolicyMapper.findByRunId(301L))
                .thenReturn(List.of(node3, node4));
        when(dependencyMapper.findByRunId(301L))
                .thenReturn(List.of(dependency));
        when(toolCallMapper.findByRunId(301L)).thenReturn(List.of(call));

        var trace = service.trace(301L, "alice");

        assertThat(trace.runId()).isEqualTo(301L);
        assertThat(trace.workflowVersion()).isEqualTo("career-planner-v3");
        assertThat(trace.traceRevision()).isEqualTo(7L);
        assertThat(trace.plan()).satisfies(plan -> {
            assertThat(plan.artifactId()).isEqualTo(901L);
            assertThat(plan.planHash()).isEqualTo("a".repeat(64));
            assertThat(plan.status()).isEqualTo(AgentPlanStatus.ACCEPTED.name());
            assertThat(plan.nodes()).hasSize(2);
            assertThat(plan.nodes().get(1).dependsOn())
                    .containsExactly("node-jd");
        });
        assertThat(trace.budget()).satisfies(budget -> {
            assertThat(budget.maxSteps()).isEqualTo(10);
            assertThat(budget.maxToolCalls()).isEqualTo(12);
            assertThat(budget.usedToolCalls()).isEqualTo(2);
            assertThat(budget.maxModelCalls()).isEqualTo(3);
            assertThat(budget.usedModelCalls()).isEqualTo(1);
            assertThat(budget.runTimeoutMs()).isEqualTo(600_000L);
            assertThat(budget.stepTimeoutMs()).isEqualTo(45_000L);
            assertThat(budget.stepMaxAttempts()).isEqualTo(2);
        });
        assertThat(trace.calls()).singleElement().satisfies(result -> {
            assertThat(result.id()).isEqualTo(801L);
            assertThat(result.planNodeId()).isEqualTo("node-gap");
            assertThat(result.inputArtifactIds()).containsExactly(501L, 502L);
            assertThat(result.status()).isEqualTo(ToolCallStatus.SUCCEEDED.name());
            assertThat(result.outputHash()).isEqualTo("d".repeat(64));
            assertThat(result.resultArtifactId()).isEqualTo(503L);
            assertThat(result.errorCode()).isNull();
        });
    }

    @Test
    void shouldCheckOwnershipBeforeDisclosingWhetherA3PolicyExists() {
        when(runMapper.findOwned(301L, "bob")).thenReturn(null);

        assertThatThrownBy(() -> service.trace(301L, "bob"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND)
                );

        verifyNoInteractions(
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper,
                dependencyMapper,
                toolCallMapper
        );
    }

    @Test
    void shouldRejectTraceForAnOwnedHistoricalA2RunWithoutInventingAPlan() {
        when(runMapper.findOwned(301L, "alice")).thenReturn(run());
        when(runPolicyMapper.findByRunId(301L)).thenReturn(null);

        assertThatThrownBy(() -> service.trace(301L, "alice"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("尚未建立 A3");

        verifyNoInteractions(
                stepMapper,
                stepPolicyMapper,
                dependencyMapper,
                toolCallMapper
        );
    }

    @Test
    void shouldFailClosedWhenRequestSummaryContainsInvalidArtifactIds() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 10, 0);
        ToolCallEntity call = call(now);
        call.setRequestSummaryJson(
                "{\"inputArtifactIds\":[501,501],"
                        + "\"resumeText\":\"must-never-leak\"}"
        );
        AgentStepEntity step = step(404L, 4, "ANALYZE_GAP");
        AgentStepPolicyEntity node = node(404L, "node-gap", "GAP_ANALYSIS");
        when(runMapper.findOwned(301L, "alice")).thenReturn(run());
        when(runPolicyMapper.findByRunId(301L))
                .thenReturn(runPolicy(now.plusMinutes(10)));
        when(stepMapper.findByRunId(301L)).thenReturn(List.of(step));
        when(stepPolicyMapper.findByRunId(301L)).thenReturn(List.of(node));
        when(dependencyMapper.findByRunId(301L)).thenReturn(List.of());
        when(toolCallMapper.findByRunId(301L)).thenReturn(List.of(call));

        assertThatThrownBy(() -> service.trace(301L, "alice"))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    assertThat(exception.getErrorCode())
                            .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT);
                    assertThat(exception.getMessage())
                            .doesNotContain("must-never-leak");
                });
    }

    @Test
    void shouldFailClosedWhenToolCallContractDiffersFromTheFrozenNode() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 10, 0);
        ToolCallEntity call = call(now);
        call.setToolVersion("9.9.9");
        AgentStepEntity step = step(404L, 4, "ANALYZE_GAP");
        AgentStepPolicyEntity node = node(404L, "node-gap", "GAP_ANALYSIS");
        when(runMapper.findOwned(301L, "alice")).thenReturn(run());
        when(runPolicyMapper.findByRunId(301L))
                .thenReturn(runPolicy(now.plusMinutes(10)));
        when(stepMapper.findByRunId(301L)).thenReturn(List.of(step));
        when(stepPolicyMapper.findByRunId(301L)).thenReturn(List.of(node));
        when(dependencyMapper.findByRunId(301L)).thenReturn(List.of());
        when(toolCallMapper.findByRunId(301L)).thenReturn(List.of(call));

        assertThatThrownBy(() -> service.trace(301L, "alice"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
                )
                .hasMessageContaining("冻结节点契约");
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setWorkflowVersion("career-planner-v3");
        run.setStatus(AgentRunStatus.RUNNING.name());
        return run;
    }

    private AgentRunPolicyEntity runPolicy(LocalDateTime deadline) {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlanArtifactId(901L);
        policy.setPlanHash("a".repeat(64));
        policy.setPlannerVersion("planner-v1");
        policy.setPolicyVersion("policy-v1");
        policy.setToolRegistryHash("b".repeat(64));
        policy.setPlanStatus(AgentPlanStatus.ACCEPTED.name());
        policy.setMaxSteps(10);
        policy.setMaxToolCalls(12);
        policy.setUsedToolCalls(2);
        policy.setMaxModelCalls(3);
        policy.setUsedModelCalls(1);
        policy.setRunTimeoutMs(600_000L);
        policy.setStepTimeoutMs(45_000L);
        policy.setStepMaxAttempts(2);
        policy.setDeadlineAt(deadline);
        policy.setTraceRevision(7L);
        return policy;
    }

    private AgentStepEntity step(Long id, int stepNo, String type) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(id);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(type);
        step.setStatus(AgentStepStatus.SUCCEEDED.name());
        return step;
    }

    private AgentStepPolicyEntity node(
            Long stepId,
            String nodeId,
            String artifactType
    ) {
        AgentStepPolicyEntity node = new AgentStepPolicyEntity();
        node.setStepId(stepId);
        node.setRunId(301L);
        node.setNodeId(nodeId);
        node.setArtifactType(artifactType);
        node.setToolName("gap-analyzer");
        node.setToolVersion("1.0.0");
        node.setInputSchema("career-agent.gap-analysis-input");
        node.setOutputSchema("career-agent.gap-report");
        node.setSchemaVersion("1.0.0");
        node.setExecutionKind("DETERMINISTIC");
        node.setTimeoutMs(5_000L);
        node.setMaxAttempts(2);
        node.setModelCallCost(0);
        node.setFailurePolicy("RETRY_THEN_FAIL");
        return node;
    }

    private ToolCallEntity call(LocalDateTime started) {
        ToolCallEntity call = new ToolCallEntity();
        call.setId(801L);
        call.setRunId(301L);
        call.setStepId(404L);
        call.setAttemptNo(1);
        call.setCallNo(1);
        call.setExecutionToken("11111111-1111-1111-1111-111111111111");
        call.setToolName("gap-analyzer");
        call.setToolVersion("1.0.0");
        call.setInputSchema("career-agent.gap-analysis-input");
        call.setOutputSchema("career-agent.gap-report");
        call.setSchemaVersion("1.0.0");
        call.setStatus(ToolCallStatus.SUCCEEDED.name());
        call.setInputHash("c".repeat(64));
        call.setOutputHash("d".repeat(64));
        call.setRequestSummaryJson(
                "{\"inputArtifactIds\":[501,502]}"
        );
        call.setResultArtifactId(503L);
        call.setModelCallCost(0);
        call.setResultSource("LOCAL");
        call.setLatencyMs(12L);
        call.setRetryable(false);
        call.setStartedAt(started);
        call.setDeadlineAt(started.plusSeconds(5));
        call.setFinishedAt(started.plusNanos(12_000_000));
        return call;
    }
}
