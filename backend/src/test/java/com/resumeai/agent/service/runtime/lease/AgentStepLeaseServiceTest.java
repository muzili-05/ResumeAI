package com.resumeai.agent.service.runtime.lease;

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
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A3 Step 认领必须同时受计划状态、截止时间和尝试预算约束。 */
class AgentStepLeaseServiceTest {
    private static final String JOB_TOKEN =
            "22222222-2222-2222-2222-222222222222";

    private AgentRunMapper runMapper;
    private AiJobMapper aiJobMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepMapper stepMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentStepLeaseService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        service = new AgentStepLeaseService(
                runMapper,
                aiJobMapper,
                runPolicyMapper,
                stepMapper,
                stepPolicyMapper
        );
    }

    @Test
    void shouldClaimAcceptedBusinessStepAndFreezePolicyLeaseDeadline() {
        LocalDateTime requestedAt = LocalDateTime.now().minusMinutes(1);
        LocalDateTime runDeadline = LocalDateTime.now().plusMinutes(5);
        AgentStepEntity pending = step(AgentStepType.REWRITE_RESUME, 1);
        AgentStepEntity claimed = step(AgentStepType.REWRITE_RESUME, 2);
        claimed.setStatus(AgentStepStatus.RUNNING.name());
        claimed.setExecutionToken("token-1");
        AgentStepPolicyEntity stepPolicy = stepPolicy(45_000, 2);
        stubContext(
                pending,
                runPolicy(AgentPlanStatus.ACCEPTED, runDeadline),
                stepPolicy
        );
        when(stepMapper.claim(eq(406L), eq("token-1"), any()))
                .thenReturn(1);
        when(stepMapper.selectById(406L)).thenReturn(claimed);
        when(stepPolicyMapper.markClaimed(eq(406L), any(), any()))
                .thenReturn(1);

        LocalDateTime beforeClaim = LocalDateTime.now();
        AgentStepEntity result = claim("token-1", requestedAt);
        LocalDateTime afterClaim = LocalDateTime.now();

        assertThat(result).isSameAs(claimed);
        ArgumentCaptor<LocalDateTime> leaseDeadline =
                ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> effectiveNow =
                ArgumentCaptor.forClass(LocalDateTime.class);
        verify(stepPolicyMapper).markClaimed(
                eq(406L),
                leaseDeadline.capture(),
                effectiveNow.capture()
        );
        assertThat(effectiveNow.getValue())
                .isBetween(beforeClaim, afterClaim)
                .isAfter(requestedAt);
        assertThat(leaseDeadline.getValue())
                .isEqualTo(effectiveNow.getValue().plusSeconds(45))
                .isBeforeOrEqualTo(runDeadline);
    }

    @Test
    void shouldNeverExtendStepLeasePastFrozenRunDeadline() {
        LocalDateTime requestedAt = LocalDateTime.now().minusMinutes(1);
        LocalDateTime runDeadline = LocalDateTime.now().plusSeconds(10);
        AgentStepEntity pending = step(AgentStepType.REWRITE_RESUME, 1);
        AgentStepEntity claimed = step(AgentStepType.REWRITE_RESUME, 2);
        claimed.setStatus(AgentStepStatus.RUNNING.name());
        claimed.setExecutionToken("token-1");
        stubContext(
                pending,
                runPolicy(AgentPlanStatus.ACCEPTED, runDeadline),
                stepPolicy(45_000, 2)
        );
        when(stepMapper.claim(eq(406L), eq("token-1"), any()))
                .thenReturn(1);
        when(stepMapper.selectById(406L)).thenReturn(claimed);
        when(stepPolicyMapper.markClaimed(eq(406L), any(), any()))
                .thenReturn(1);

        assertThat(claim("token-1", requestedAt)).isSameAs(claimed);

        ArgumentCaptor<LocalDateTime> leaseDeadline =
                ArgumentCaptor.forClass(LocalDateTime.class);
        verify(stepPolicyMapper).markClaimed(
                eq(406L),
                leaseDeadline.capture(),
                any()
        );
        assertThat(leaseDeadline.getValue()).isEqualTo(runDeadline);
    }

    @Test
    void shouldAllowPlanControlStepOnlyWhilePlanIsPending() {
        LocalDateTime requestedAt = LocalDateTime.now().minusSeconds(1);
        AgentStepEntity planStep = step(AgentStepType.PLAN, 0);
        AgentStepEntity claimed = step(AgentStepType.PLAN, 1);
        claimed.setStatus(AgentStepStatus.RUNNING.name());
        claimed.setExecutionToken("plan-token");
        stubContext(
                planStep,
                runPolicy(
                        AgentPlanStatus.PENDING,
                        LocalDateTime.now().plusMinutes(5)
                ),
                null
        );
        when(stepMapper.claim(eq(406L), eq("plan-token"), any()))
                .thenReturn(1);
        when(stepMapper.selectById(406L)).thenReturn(claimed);

        assertThat(claim("plan-token", requestedAt))
                .isSameAs(claimed);

        verify(stepPolicyMapper, never()).markClaimed(any(), any(), any());
    }

    @Test
    void shouldNotClaimBusinessStepBeforePlanIsAccepted() {
        LocalDateTime requestedAt = LocalDateTime.now();
        stubContext(
                step(AgentStepType.ANALYZE_JD, 0),
                runPolicy(
                        AgentPlanStatus.PENDING,
                        LocalDateTime.now().plusMinutes(5)
                ),
                stepPolicy(5_000, 1)
        );

        assertThat(claim("token-1", requestedAt)).isNull();

        verify(stepMapper, never()).claim(any(), any(), any());
    }

    @Test
    void shouldNeverClaimASecondRootWhileAnotherStepIsRunning() {
        AgentStepEntity activeRoot = step(AgentStepType.ANALYZE_JD, 1);
        activeRoot.setId(403L);
        activeRoot.setStatus(AgentStepStatus.RUNNING.name());
        activeRoot.setExecutionToken("active-token");
        stubContext(
                step(AgentStepType.EXTRACT_EVIDENCE, 0),
                runPolicy(
                        AgentPlanStatus.ACCEPTED,
                        LocalDateTime.now().plusMinutes(5)
                ),
                stepPolicy(5_000, 1)
        );
        when(stepMapper.findRunningByRunId(301L))
                .thenReturn(List.of(activeRoot));

        assertThat(claim("second-token", LocalDateTime.now())).isNull();

        verify(stepMapper, never()).claim(any(), any(), any());
    }

    @Test
    void shouldNotClaimAtRunDeadlineOrAfterAttemptBudgetIsExhausted() {
        LocalDateTime requestedAt = LocalDateTime.now();
        AgentStepEntity pending = step(AgentStepType.REWRITE_RESUME, 2);
        stubContext(
                pending,
                runPolicy(
                        AgentPlanStatus.ACCEPTED,
                        LocalDateTime.now().plusMinutes(5)
                ),
                stepPolicy(45_000, 2)
        );

        assertThat(claim("token-1", requestedAt)).isNull();
        verify(stepMapper, never()).claim(any(), any(), any());

        AgentRunPolicyEntity expired =
                runPolicy(
                        AgentPlanStatus.ACCEPTED,
                        LocalDateTime.now().minusNanos(1)
                );
        when(runPolicyMapper.findByRunIdForUpdate(301L)).thenReturn(expired);
        pending.setAttemptCount(0);

        assertThat(claim("token-2", requestedAt)).isNull();
        verify(stepMapper, never()).claim(any(), any(), any());
    }

    @Test
    void shouldRejectOldJobGenerationBeforeTouchingStepState() {
        AgentStepEntity pending = step(AgentStepType.REWRITE_RESUME, 1);
        stubContext(
                pending,
                runPolicy(
                        AgentPlanStatus.ACCEPTED,
                        LocalDateTime.now().plusMinutes(5)
                ),
                stepPolicy(45_000, 2)
        );

        AgentStepEntity result = service.claim(
                88L,
                "old-job-token",
                301L,
                406L,
                "old-step-token",
                LocalDateTime.now()
        );

        assertThat(result).isNull();
        assertThat(pending.getAttemptCount()).isEqualTo(1);
        verify(stepMapper, never()).findByIdForUpdate(any());
        verify(stepMapper, never()).claim(any(), any(), any());
        verify(stepPolicyMapper, never()).markClaimed(any(), any(), any());
    }

    private void stubContext(
            AgentStepEntity step,
            AgentRunPolicyEntity runPolicy,
            AgentStepPolicyEntity stepPolicy
    ) {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run());
        when(aiJobMapper.lockActiveClaim(88L, JOB_TOKEN)).thenReturn(88L);
        when(stepMapper.currentDatabaseTime())
                .thenAnswer(invocation -> LocalDateTime.now());
        when(stepMapper.findByIdForUpdate(406L)).thenReturn(step);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy);
        when(stepPolicyMapper.findByStepIdForUpdate(406L))
                .thenReturn(stepPolicy);
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        return run;
    }

    private AgentStepEntity claim(
            String stepExecutionToken,
            LocalDateTime requestedAt
    ) {
        return service.claim(
                88L,
                JOB_TOKEN,
                301L,
                406L,
                stepExecutionToken,
                requestedAt
        );
    }

    private AgentStepEntity step(AgentStepType type, int attemptCount) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(406L);
        step.setRunId(301L);
        step.setStepNo(type == AgentStepType.PLAN ? 2 : 6);
        step.setStepType(type.name());
        step.setStatus(AgentStepStatus.PENDING.name());
        step.setAttemptCount(attemptCount);
        return step;
    }

    private AgentRunPolicyEntity runPolicy(
            AgentPlanStatus planStatus,
            LocalDateTime deadline
    ) {
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(301L);
        policy.setPlanStatus(planStatus.name());
        policy.setStepMaxAttempts(2);
        policy.setDeadlineAt(deadline);
        return policy;
    }

    private AgentStepPolicyEntity stepPolicy(
            long timeoutMs,
            int maxAttempts
    ) {
        AgentStepPolicyEntity policy = new AgentStepPolicyEntity();
        policy.setStepId(406L);
        policy.setRunId(301L);
        policy.setTimeoutMs(timeoutMs);
        policy.setMaxAttempts(maxAttempts);
        return policy;
    }
}
