package com.resumeai.agent.dto;

import java.util.List;

/** 当前用户拥有的 Agent Run 及固定步骤时间线。 */
public record AgentRunDetailResponse(
        Long id,
        Long aiJobId,
        Long resumeId,
        String status,
        int checkpointStepNo,
        int totalSteps,
        String errorCode,
        String errorMessage,
        List<AgentStepResponse> steps
) {
}
