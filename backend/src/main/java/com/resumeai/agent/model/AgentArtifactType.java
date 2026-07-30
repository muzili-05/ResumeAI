package com.resumeai.agent.model;

/** 每个成功步骤生成的不可变检查点产物类型。 */
public enum AgentArtifactType {
    GOAL_VALIDATION,
    EXECUTION_PLAN,
    JD_PROFILE,
    RESUME_EVIDENCE_SNAPSHOT,
    GAP_ANALYSIS,
    REWRITE_DRAFT,
    FACT_CHECK_REPORT,
    FINAL_REPORT
}
