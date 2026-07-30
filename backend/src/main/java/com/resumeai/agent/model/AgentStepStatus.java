package com.resumeai.agent.model;

/** Agent 固定工作流步骤状态。 */
public enum AgentStepStatus {
    PENDING,
    RUNNING,
    WAITING_HUMAN,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
