package com.resumeai.agent.service.planning;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.planning.AgentPlanValidator;
import com.resumeai.agent.planning.ExecutionPlan;
import com.resumeai.agent.planning.FixedSixNodePlanner;
import com.resumeai.agent.planning.PlanCandidate;
import com.resumeai.agent.planning.PlanningInput;
import com.resumeai.agent.planning.RunBudgetSnapshot;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.model.AiJobType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 受控 Planner 只能读取冻结版本与预算快照。 */
class ControlledAgentPlanningServiceTest {
    private AgentRunInputService runInputService;
    private AgentRunPolicyMapper runPolicyMapper;
    private FixedSixNodePlanner planner;
    private AgentPlanValidator validator;
    private ControlledAgentPlanningService service;

    @BeforeEach
    void setUp() {
        runInputService = mock(AgentRunInputService.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        planner = mock(FixedSixNodePlanner.class);
        validator = mock(AgentPlanValidator.class);
        service = new ControlledAgentPlanningService(
                runInputService,
                runPolicyMapper,
                planner,
                validator
        );
    }

    @Test
    void shouldBuildPlanOnlyFromFrozenInputVersionsAndRunBudget() {
        AiJobEntity job = job();
        AgentRunEntity run = run();
        AgentRunInputEntity inputSnapshot = new AgentRunInputEntity();
        inputSnapshot.setResumeContentVersion("rv_" + "a".repeat(64));
        inputSnapshot.setJdContentVersion("jdv_" + "b".repeat(64));
        AgentRunPolicyEntity policy = policy();
        PlanCandidate candidate = mock(PlanCandidate.class);
        ExecutionPlan expected = mock(ExecutionPlan.class);

        when(runInputService.require(301L)).thenReturn(inputSnapshot);
        when(runPolicyMapper.findByRunId(301L)).thenReturn(policy);
        when(planner.create(org.mockito.ArgumentMatchers.any()))
                .thenReturn(candidate);
        when(validator.validate(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(candidate),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("controlled-planner-v1"),
                org.mockito.ArgumentMatchers.eq("controlled-policy-v1")
        )).thenReturn(expected);

        ExecutionPlan actual = service.plan(job, run);

        assertThat(actual).isSameAs(expected);
        ArgumentCaptor<PlanningInput> planningInput =
                ArgumentCaptor.forClass(PlanningInput.class);
        verify(planner).create(planningInput.capture());
        assertThat(planningInput.getValue()).isEqualTo(new PlanningInput(
                AiJobType.RESUME_OPTIMIZATION,
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION,
                inputSnapshot.getResumeContentVersion(),
                inputSnapshot.getJdContentVersion()
        ));

        ArgumentCaptor<RunBudgetSnapshot> budget =
                ArgumentCaptor.forClass(RunBudgetSnapshot.class);
        verify(validator).validate(
                planningInput.capture(),
                org.mockito.ArgumentMatchers.eq(candidate),
                budget.capture(),
                org.mockito.ArgumentMatchers.eq("controlled-planner-v1"),
                org.mockito.ArgumentMatchers.eq("controlled-policy-v1")
        );
        assertThat(planningInput.getAllValues().get(1))
                .isEqualTo(planningInput.getAllValues().get(0));
        assertThat(budget.getValue()).isEqualTo(new RunBudgetSnapshot(
                8,
                8,
                2,
                600_000,
                45_000,
                2
        ));
    }

    @Test
    void shouldFailClosedBeforeReadingSnapshotsWhenRunContextDoesNotMatchJob() {
        AgentRunEntity mismatched = run();
        mismatched.setResumeId(999L);

        assertThatIllegalStateException()
                .isThrownBy(() -> service.plan(job(), mismatched))
                .withMessageContaining("上下文不一致");

        verifyNoInteractions(runInputService, runPolicyMapper, planner, validator);
    }

    @Test
    void shouldRejectControlledRunWithoutFrozenPolicy() {
        when(runInputService.require(301L))
                .thenReturn(new AgentRunInputEntity());
        when(runPolicyMapper.findByRunId(301L)).thenReturn(null);

        assertThatIllegalStateException()
                .isThrownBy(() -> service.plan(job(), run()))
                .withMessageContaining("冻结执行策略");

        verifyNoInteractions(planner, validator);
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setResumeId(7L);
        job.setJobType(AiJobType.RESUME_OPTIMIZATION.name());
        return job;
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setResumeId(7L);
        run.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        return run;
    }

    private AgentRunPolicyEntity policy() {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlannerVersion("controlled-planner-v1");
        policy.setPolicyVersion("controlled-policy-v1");
        policy.setMaxSteps(8);
        policy.setMaxToolCalls(8);
        policy.setMaxModelCalls(2);
        policy.setRunTimeoutMs(600_000L);
        policy.setStepTimeoutMs(45_000L);
        policy.setStepMaxAttempts(2);
        return policy;
    }
}
