package com.resumeai.agent.planning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 已通过白名单、DAG 和预算校验的不可变执行计划。 */
public record ExecutionPlan(
        @NotBlank @Pattern(regexp = "1\\.0\\.0") String schemaVersion,
        @Min(1) int planVersion,
        @NotBlank @Size(max = 40) String workflowVersion,
        @NotBlank @Size(max = 40) String plannerVersion,
        @NotBlank @Size(max = 40) String policyVersion,
        @NotNull PlannerSource plannerSource,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String toolRegistryHash,
        @NotNull @Valid RunBudgetSnapshot budget,
        @NotNull @Size(min = 1, max = 16)
        List<@NotNull @Valid PlannedNode> nodes,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String planHash
) {
    public ExecutionPlan {
        nodes = nodes == null ? null : List.copyOf(nodes);
    }
}
