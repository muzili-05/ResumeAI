package com.resumeai.agent.planning;

import com.resumeai.aijob.model.AiJobType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Planner 的最小可信输入。
 *
 * <p>这里只传目标枚举和内容版本，不传原始简历、JD 或用户可注入的指令。</p>
 */
public record PlanningInput(
        @NotNull AiJobType goalType,
        @NotBlank @Size(max = 40) String workflowVersion,
        @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
        @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion
) {
}
