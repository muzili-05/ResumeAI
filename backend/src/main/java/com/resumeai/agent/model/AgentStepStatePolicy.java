package com.resumeai.agent.model;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Agent Step 状态迁移白名单。 */
public final class AgentStepStatePolicy {

    private static final Map<AgentStepStatus, Set<AgentStepStatus>> ALLOWED = Map.of(
            AgentStepStatus.PENDING,
            EnumSet.of(AgentStepStatus.RUNNING, AgentStepStatus.CANCELLED),
            AgentStepStatus.RUNNING,
            EnumSet.of(
                    AgentStepStatus.PENDING,
                    AgentStepStatus.WAITING_HUMAN,
                    AgentStepStatus.SUCCEEDED,
                    AgentStepStatus.FAILED,
                    AgentStepStatus.CANCELLED
            ),
            AgentStepStatus.WAITING_HUMAN,
            EnumSet.of(
                    AgentStepStatus.RUNNING,
                    AgentStepStatus.FAILED,
                    AgentStepStatus.CANCELLED
            ),
            AgentStepStatus.FAILED,
            EnumSet.of(AgentStepStatus.PENDING),
            AgentStepStatus.SUCCEEDED,
            EnumSet.noneOf(AgentStepStatus.class),
            AgentStepStatus.CANCELLED,
            EnumSet.noneOf(AgentStepStatus.class)
    );

    private AgentStepStatePolicy() {
    }

    /** 判断一次 Step 状态变化是否在白名单内。 */
    public static boolean canTransition(AgentStepStatus from, AgentStepStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }
}
