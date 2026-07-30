package com.resumeai.agent.planning;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Run 创建时冻结的预算；运行中配置变化不能修改该快照。 */
public record RunBudgetSnapshot(
        @Min(2) @Max(64) int maxSteps,
        @Min(0) @Max(128) int maxToolCalls,
        @Min(0) @Max(32) int maxModelCalls,
        @Min(1_000) @Max(86_400_000) long runTimeoutMs,
        @Min(1_000) @Max(300_000) long stepTimeoutMs,
        @Min(1) @Max(8) int stepMaxAttempts
) {
}
