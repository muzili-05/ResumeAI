package com.resumeai.agent.model;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Run 状态机的完整迁移矩阵测试。
 *
 * <p>这里把允许的边作为业务契约列出，并遍历全部状态组合，避免新增状态后只补了
 * “成功路径”却意外放开非法迁移。</p>
 */
class AgentRunStatePolicyTest {

    @Test
    void shouldMatchTheCompleteRunTransitionMatrix() {
        Map<AgentRunStatus, Set<AgentRunStatus>> expectedTransitions = Map.of(
                AgentRunStatus.CREATED,
                Set.of(AgentRunStatus.RUNNING, AgentRunStatus.CANCELLED),
                AgentRunStatus.RUNNING,
                Set.of(
                        AgentRunStatus.WAITING_HUMAN,
                        AgentRunStatus.SUCCEEDED,
                        AgentRunStatus.FAILED,
                        AgentRunStatus.CANCELLED
                ),
                AgentRunStatus.WAITING_HUMAN,
                Set.of(
                        AgentRunStatus.RUNNING,
                        AgentRunStatus.FAILED,
                        AgentRunStatus.CANCELLED
                ),
                AgentRunStatus.FAILED,
                Set.of(AgentRunStatus.RUNNING),
                AgentRunStatus.SUCCEEDED,
                Set.of(),
                AgentRunStatus.CANCELLED,
                Set.of()
        );

        for (AgentRunStatus from : AgentRunStatus.values()) {
            for (AgentRunStatus to : AgentRunStatus.values()) {
                assertThat(AgentRunStatePolicy.canTransition(from, to))
                        .as("Run transition %s -> %s", from, to)
                        .isEqualTo(expectedTransitions.get(from).contains(to));
            }
        }
    }

    @Test
    void shouldKeepSucceededAndCancelledAsTerminalStates() {
        assertThat(AgentRunStatus.values())
                .noneMatch(target -> AgentRunStatePolicy.canTransition(
                        AgentRunStatus.SUCCEEDED,
                        target
                ))
                .noneMatch(target -> AgentRunStatePolicy.canTransition(
                        AgentRunStatus.CANCELLED,
                        target
                ));
    }
}
