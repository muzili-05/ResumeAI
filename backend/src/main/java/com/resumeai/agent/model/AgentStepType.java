package com.resumeai.agent.model;

/**
 * Career Agent 的稳定步骤类型。
 *
 * <p>枚举声明顺序不再等同于所有历史工作流的步骤号。A2 没有 {@link #PLAN}，
 * A3 由版本化工作流定义显式保存步骤号，避免升级后错误解释历史 Run。</p>
 */
public enum AgentStepType {
    VALIDATE_GOAL,
    PLAN,
    ANALYZE_JD,
    EXTRACT_EVIDENCE,
    ANALYZE_GAP,
    REWRITE_RESUME,
    FACT_CHECK,
    GENERATE_REPORT
}
