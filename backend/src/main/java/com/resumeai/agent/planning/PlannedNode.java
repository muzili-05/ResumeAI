package com.resumeai.agent.planning;

import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 经服务端 Registry 补全并取得执行权的节点。 */
public record PlannedNode(
        @Min(3) int stepNo,
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,39}") String nodeId,
        @NotNull AgentStepType stepType,
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,63}") String toolName,
        @NotBlank @Pattern(regexp = "[0-9]+\\.[0-9]+\\.[0-9]+")
        String toolVersion,
        @NotNull AgentArtifactType artifactType,
        @NotBlank String inputSchema,
        @NotBlank String outputSchema,
        @NotBlank @Pattern(regexp = "[0-9]+\\.[0-9]+\\.[0-9]+")
        String schemaVersion,
        @NotNull @Size(max = 8) List<@NotBlank String> dependsOn,
        @Min(1_000) long timeoutMs,
        @Min(1) int maxAttempts,
        @Min(0) int modelCallCost,
        @NotNull FailurePolicy failurePolicy
) {
    public PlannedNode {
        dependsOn = dependsOn == null ? null : List.copyOf(dependsOn);
    }
}
