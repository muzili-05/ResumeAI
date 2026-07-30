package com.resumeai.agent.tool;

import jakarta.validation.constraints.NotBlank;

/** 持久化到 Artifact envelope 的工具和 Schema 版本。 */
public record AgentToolContract(
        @NotBlank String toolName,
        @NotBlank String toolVersion,
        @NotBlank String inputSchema,
        @NotBlank String outputSchema,
        @NotBlank String schemaVersion,
        @NotBlank String inputSchemaResource,
        @NotBlank String outputSchemaResource
) {
}
