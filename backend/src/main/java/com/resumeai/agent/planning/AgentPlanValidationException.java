package com.resumeai.agent.planning;

/** 非法计划统一失败关闭，异常不回显原始候选内容。 */
public class AgentPlanValidationException extends RuntimeException {
    private final PlanValidationError error;

    public AgentPlanValidationException(PlanValidationError error) {
        super("Agent 计划被拒绝，原因=" + error.name());
        this.error = error;
    }

    public AgentPlanValidationException(
            PlanValidationError error,
            Throwable cause
    ) {
        super("Agent 计划被拒绝，原因=" + error.name(), cause);
        this.error = error;
    }

    public PlanValidationError error() {
        return error;
    }
}
