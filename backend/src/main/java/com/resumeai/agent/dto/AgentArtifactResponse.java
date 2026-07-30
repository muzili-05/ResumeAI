package com.resumeai.agent.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/** 通过归属校验和 SHA-256 完整性校验后的 Agent 产物。 */
public record AgentArtifactResponse(
        Long id,
        Long runId,
        Long producerStepId,
        String artifactType,
        int artifactVersion,
        JsonNode content,
        String contentHash,
        LocalDateTime createdAt
) {
}
