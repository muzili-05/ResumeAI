package com.resumeai.agent.tool;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 工具运行时所需的最小身份信息，不传入 JWT 或密钥。 */
public record AgentToolContext(
        @NotNull @Positive Long runId,
        @NotNull @Positive Long stepId,
        @NotBlank String ownerUsername,
        @NotNull @Positive Long resumeId
) {
}
