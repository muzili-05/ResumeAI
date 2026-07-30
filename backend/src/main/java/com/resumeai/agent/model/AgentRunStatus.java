package com.resumeai.agent.model;

/**
 * Agent Run 生命周期。
 *
 * <p>受控工作流没有 PLANNING 状态；计划本身由固定的 VALIDATE_GOAL/PLAN
 * 步骤表达。A4 事实门禁需要用户处理无证据 Claim 时进入 WAITING_HUMAN，
 * 回答完成后再恢复为 RUNNING。</p>
 */
public enum AgentRunStatus {
    CREATED,
    RUNNING,
    WAITING_HUMAN,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
