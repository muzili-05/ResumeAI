package com.resumeai.agent.planning;

/** A3 Planner 输入、候选输出与批准计划的稳定 Schema 标识。 */
public final class AgentPlanningContracts {
    public static final String VERSION = "1.0.0";
    public static final String PLANNING_INPUT_SCHEMA =
            "career-agent.planning-input";
    public static final String PLAN_CANDIDATE_SCHEMA =
            "career-agent.plan-candidate";
    public static final String EXECUTION_PLAN_SCHEMA =
            "career-agent.execution-plan";
    public static final String PLANNING_INPUT_RESOURCE =
            "agent/schemas/planning-input-v1.schema.json";
    public static final String PLAN_CANDIDATE_RESOURCE =
            "agent/schemas/plan-candidate-v1.schema.json";
    public static final String EXECUTION_PLAN_RESOURCE =
            "agent/schemas/execution-plan-v1.schema.json";

    private AgentPlanningContracts() {
    }
}
