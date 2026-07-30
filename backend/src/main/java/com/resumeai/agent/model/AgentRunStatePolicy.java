package com.resumeai.agent.model;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Agent Run 状态迁移白名单。
 *
 * <p>Java 策略用于提前拒绝非法操作，Mapper 的 expected status 条件更新负责最终的
 * 并发约束，两层不能互相替代。</p>
 */
public final class AgentRunStatePolicy {

    private static final Map<AgentRunStatus, Set<AgentRunStatus>> ALLOWED = Map.of(
            AgentRunStatus.CREATED,
            EnumSet.of(AgentRunStatus.RUNNING, AgentRunStatus.CANCELLED),
            AgentRunStatus.RUNNING,
            EnumSet.of(
                    AgentRunStatus.WAITING_HUMAN,
                    AgentRunStatus.SUCCEEDED,
                    AgentRunStatus.FAILED,
                    AgentRunStatus.CANCELLED
            ),
            AgentRunStatus.WAITING_HUMAN,
            EnumSet.of(
                    AgentRunStatus.RUNNING,
                    AgentRunStatus.FAILED,
                    AgentRunStatus.CANCELLED
            ),
            AgentRunStatus.FAILED,
            EnumSet.of(AgentRunStatus.RUNNING),
            AgentRunStatus.SUCCEEDED,
            EnumSet.noneOf(AgentRunStatus.class),
            AgentRunStatus.CANCELLED,
            EnumSet.noneOf(AgentRunStatus.class)
    );

    private AgentRunStatePolicy() {
    }

    /** 判断一次 Run 状态变化是否在白名单内。 */
    public static boolean canTransition(AgentRunStatus from, AgentRunStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }
}
