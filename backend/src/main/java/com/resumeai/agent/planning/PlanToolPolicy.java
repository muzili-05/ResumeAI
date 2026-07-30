package com.resumeai.agent.planning;

import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolKey;

/** 服务端冻结的 Step、工具、产物和资源策略。 */
public record PlanToolPolicy(
        String nodeId,
        AgentStepType stepType,
        AgentToolKey toolKey,
        AgentToolContract toolContract,
        AgentArtifactType artifactType,
        long timeoutMs,
        int maxAttempts,
        int modelCallCost,
        FailurePolicy failurePolicy
) {
}
