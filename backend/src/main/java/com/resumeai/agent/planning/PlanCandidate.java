package com.resumeai.agent.planning;

import com.resumeai.agent.model.AgentStepType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Planner 产生但尚未取得执行权的候选计划。
 *
 * <p>候选节点故意不包含参数、预算、超时、重试、Schema、类名或 URL。</p>
 */
public record PlanCandidate(
        @NotBlank @Pattern(regexp = "1\\.0\\.0") String schemaVersion,
        @NotNull @Size(min = 1, max = 16) List<@NotNull @Valid Node> nodes
) {
    public PlanCandidate {
        nodes = nodes == null ? null : List.copyOf(nodes);
    }

    public record Node(
            @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,39}") String nodeId,
            @NotNull AgentStepType stepType,
            @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,63}") String toolName,
            @NotBlank @Pattern(regexp = "[0-9]+\\.[0-9]+\\.[0-9]+")
            String toolVersion,
            @NotNull @Size(max = 8)
            List<@NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,39}") String>
                    dependsOn
    ) {
        public Node {
            dependsOn = dependsOn == null ? null : List.copyOf(dependsOn);
        }
    }
}
