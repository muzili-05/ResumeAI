package com.resumeai.agent.model;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Step 状态机的完整迁移矩阵测试。 */
class AgentStepStatePolicyTest {

    @Test
    void shouldMatchTheCompleteStepTransitionMatrix() {
        Map<AgentStepStatus, Set<AgentStepStatus>> expectedTransitions = Map.of(
                AgentStepStatus.PENDING,
                Set.of(AgentStepStatus.RUNNING, AgentStepStatus.CANCELLED),
                AgentStepStatus.RUNNING,
                Set.of(
                        AgentStepStatus.PENDING,
                        AgentStepStatus.WAITING_HUMAN,
                        AgentStepStatus.SUCCEEDED,
                        AgentStepStatus.FAILED,
                        AgentStepStatus.CANCELLED
                ),
                AgentStepStatus.WAITING_HUMAN,
                Set.of(
                        AgentStepStatus.RUNNING,
                        AgentStepStatus.FAILED,
                        AgentStepStatus.CANCELLED
                ),
                AgentStepStatus.FAILED,
                Set.of(AgentStepStatus.PENDING),
                AgentStepStatus.SUCCEEDED,
                Set.of(),
                AgentStepStatus.CANCELLED,
                Set.of()
        );

        for (AgentStepStatus from : AgentStepStatus.values()) {
            for (AgentStepStatus to : AgentStepStatus.values()) {
                assertThat(AgentStepStatePolicy.canTransition(from, to))
                        .as("Step transition %s -> %s", from, to)
                        .isEqualTo(expectedTransitions.get(from).contains(to));
            }
        }
    }

    @Test
    void shouldOnlyAllowFailedStepToReturnToPendingForExplicitRetry() {
        for (AgentStepStatus target : AgentStepStatus.values()) {
            assertThat(AgentStepStatePolicy.canTransition(AgentStepStatus.FAILED, target))
                    .as("FAILED -> %s", target)
                    .isEqualTo(target == AgentStepStatus.PENDING);
        }
    }

    @Test
    void shouldKeepSucceededAndCancelledAsTerminalStates() {
        assertThat(AgentStepStatus.values())
                .noneMatch(target -> AgentStepStatePolicy.canTransition(
                        AgentStepStatus.SUCCEEDED,
                        target
                ))
                .noneMatch(target -> AgentStepStatePolicy.canTransition(
                        AgentStepStatus.CANCELLED,
                        target
                ));
    }
}
