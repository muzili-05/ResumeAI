package com.resumeai.agent.service.planning;

import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepDependencyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepDependencyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentPlanningPersistenceServiceTest {
    private AgentRunMapper runMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepMapper stepMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentStepDependencyMapper dependencyMapper;
    private AgentPlanningPersistenceService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        dependencyMapper = mock(AgentStepDependencyMapper.class);
        when(stepMapper.currentDatabaseTime())
                .thenAnswer(invocation -> LocalDateTime.now());
        service = new AgentPlanningPersistenceService(
                runMapper,
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper,
                dependencyMapper
        );
    }

    @Test
    void shouldFreezeRegistryBudgetTimeoutAndDeadlineWithTheNewRun() {
        LocalDateTime databaseNow =
                LocalDateTime.of(2026, 7, 28, 10, 0, 0);
        when(stepMapper.currentDatabaseTime()).thenReturn(databaseNow);
        when(runPolicyMapper.insert(any(AgentRunPolicyEntity.class)))
                .thenReturn(1);

        AgentRunPolicyEntity result = service.createRunPolicy(
                new AgentPlanningPersistenceService.CreateRunPolicyCommand(
                        301L,
                        "planner-v1",
                        "policy-v1",
                        "a".repeat(64),
                        10,
                        12,
                        3,
                        600_000,
                        30_000,
                        2
                )
        );

        assertThat(result).satisfies(policy -> {
            assertThat(policy.getRunId()).isEqualTo(301L);
            assertThat(policy.getToolRegistryHash()).isEqualTo("a".repeat(64));
            assertThat(policy.getPlanStatus())
                    .isEqualTo(AgentPlanStatus.PENDING.name());
            assertThat(policy.getUsedToolCalls()).isZero();
            assertThat(policy.getUsedModelCalls()).isZero();
            assertThat(policy.getRunTimeoutMs()).isEqualTo(600_000L);
            assertThat(policy.getStepTimeoutMs()).isEqualTo(30_000L);
            assertThat(policy.getStepMaxAttempts()).isEqualTo(2);
            assertThat(policy.getDeadlineAt())
                    .isEqualTo(databaseNow.plusMinutes(10));
            assertThat(policy.getTraceRevision()).isZero();
        });
    }

    @Test
    void shouldRejectANonPositiveFrozenRunTimeout() {
        assertThatThrownBy(() -> service.createRunPolicy(
                new AgentPlanningPersistenceService.CreateRunPolicyCommand(
                        301L,
                        "planner-v1",
                        "policy-v1",
                        "a".repeat(64),
                        10,
                        12,
                        3,
                        0,
                        1_000,
                        2
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("预算");

        verify(runPolicyMapper, never())
                .insert(any(AgentRunPolicyEntity.class));
    }

    @Test
    void shouldMaterializePoliciesAndDependenciesBeforeAcceptingThePlan() {
        AgentRunPolicyEntity policy = runPolicy(4);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L)).thenReturn(policy);
        when(stepMapper.findByRunAndStepNo(301L, 3))
                .thenReturn(step(403L, 3, "ANALYZE_JD"));
        when(stepMapper.findByRunAndStepNo(301L, 4))
                .thenReturn(step(404L, 4, "ANALYZE_GAP"));
        when(stepPolicyMapper.insert(any(AgentStepPolicyEntity.class)))
                .thenReturn(1);
        when(dependencyMapper.insert(any())).thenReturn(1);
        when(runPolicyMapper.markPlanAccepted(
                eq(301L),
                eq(901L),
                eq("b".repeat(64)),
                any()
        )).thenReturn(1);

        service.materializeAcceptedPlan(acceptedPlan());

        ArgumentCaptor<AgentStepPolicyEntity> nodes =
                ArgumentCaptor.forClass(AgentStepPolicyEntity.class);
        verify(stepPolicyMapper,
                org.mockito.Mockito.times(2)).insert(nodes.capture());
        assertThat(nodes.getAllValues())
                .extracting(AgentStepPolicyEntity::getNodeId)
                .containsExactly("node-jd", "node-gap");
        ArgumentCaptor<AgentStepDependencyEntity> edges =
                ArgumentCaptor.forClass(AgentStepDependencyEntity.class);
        verify(dependencyMapper).insert(edges.capture());
        assertThat(edges.getValue()).satisfies(edge -> {
            assertThat(edge.getStepId()).isEqualTo(404L);
            assertThat(edge.getDependsOnStepId()).isEqualTo(403L);
        });
        verify(runPolicyMapper).markPlanAccepted(
                eq(301L),
                eq(901L),
                eq("b".repeat(64)),
                any()
        );
    }

    @Test
    void shouldRejectAPlanBuiltAgainstAnotherRegistryOrBudgetSnapshot() {
        AgentRunPolicyEntity policy = runPolicy(4);
        policy.setToolRegistryHash("f".repeat(64));
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L)).thenReturn(policy);

        assertThatThrownBy(() ->
                service.materializeAcceptedPlan(acceptedPlan())
        ).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("冻结策略");

        verify(stepPolicyMapper, never())
                .insert(any(AgentStepPolicyEntity.class));
        verify(dependencyMapper, never()).insert(any());
        verify(runPolicyMapper, never()).markPlanAccepted(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void shouldCountBothControlStepsAgainstTheFrozenMaxSteps() {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(runningRun());
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy(3));

        assertThatThrownBy(() ->
                service.materializeAcceptedPlan(acceptedPlan(3))
        ).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("maxSteps");

        verify(stepPolicyMapper, never())
                .insert(any(AgentStepPolicyEntity.class));
    }

    @Test
    void shouldAllowARejectionBeforeCanonicalPlanHashExists() {
        when(runPolicyMapper.markPlanRejected(
                eq(301L),
                eq(null),
                eq("PLAN_BUDGET_EXCEEDED"),
                any()
        )).thenReturn(1);

        service.rejectPlan(
                new AgentPlanningPersistenceService.RejectedPlanCommand(
                        301L,
                        null,
                        "PLAN_BUDGET_EXCEEDED"
                )
        );

        verify(runPolicyMapper).markPlanRejected(
                eq(301L),
                eq(null),
                eq("PLAN_BUDGET_EXCEEDED"),
                any()
        );
    }

    private AgentRunPolicyEntity runPolicy(int maxSteps) {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlannerVersion("planner-v1");
        policy.setPolicyVersion("policy-v1");
        policy.setToolRegistryHash("a".repeat(64));
        policy.setPlanStatus(AgentPlanStatus.PENDING.name());
        policy.setMaxSteps(maxSteps);
        policy.setMaxToolCalls(12);
        policy.setMaxModelCalls(3);
        policy.setRunTimeoutMs(600_000L);
        policy.setStepTimeoutMs(30_000L);
        policy.setStepMaxAttempts(2);
        return policy;
    }

    private AgentRunEntity runningRun() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setWorkflowVersion("career-planner-v3");
        return run;
    }

    private AgentPlanningPersistenceService.AcceptedPlanCommand acceptedPlan() {
        return acceptedPlan(4);
    }

    private AgentPlanningPersistenceService.AcceptedPlanCommand acceptedPlan(
            int maxSteps
    ) {
        var jd = new AgentPlanningPersistenceService.StepPolicyCommand(
                403L,
                3,
                "ANALYZE_JD",
                "node-jd",
                "JD_PROFILE",
                "jd-analyzer",
                "1.0.0",
                "career-agent.jd-analysis-input",
                "career-agent.jd-profile",
                "1.0.0",
                "DETERMINISTIC",
                5_000,
                2,
                0,
                "RETRY_THEN_FAIL"
        );
        var gap = new AgentPlanningPersistenceService.StepPolicyCommand(
                404L,
                4,
                "ANALYZE_GAP",
                "node-gap",
                "GAP_ANALYSIS",
                "gap-analyzer",
                "1.0.0",
                "career-agent.gap-analysis-input",
                "career-agent.gap-report",
                "1.0.0",
                "DETERMINISTIC",
                5_000,
                2,
                0,
                "RETRY_THEN_FAIL"
        );
        return new AgentPlanningPersistenceService.AcceptedPlanCommand(
                301L,
                901L,
                "b".repeat(64),
                "career-planner-v3",
                "planner-v1",
                "policy-v1",
                "a".repeat(64),
                maxSteps,
                12,
                3,
                600_000,
                30_000,
                2,
                List.of(jd, gap),
                List.of(
                        new AgentPlanningPersistenceService.DependencyCommand(
                                404L,
                                403L
                        )
                )
        );
    }

    private AgentStepEntity step(
            Long id,
            int stepNo,
            String stepType
    ) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(id);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(stepType);
        step.setStatus(AgentStepStatus.PENDING.name());
        return step;
    }
}
