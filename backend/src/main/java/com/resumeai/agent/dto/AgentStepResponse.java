package com.resumeai.agent.dto;

import java.time.LocalDateTime;

/** Agent 步骤时间线中的一项；只暴露脱敏摘要，不返回原始输入 JSON。 */
public record AgentStepResponse(
        Long id,
        int stepNo,
        String stepType,
        String status,
        String inputSummary,
        String outputSummary,
        Long outputArtifactId,
        int attemptCount,
        Long latencyMs,
        String errorCode,
        String errorMessage,
        LocalDateTime startedAt,
        LocalDateTime finishedAt
) {
}
