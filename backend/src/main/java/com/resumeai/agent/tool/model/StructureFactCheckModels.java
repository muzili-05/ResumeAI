package com.resumeai.agent.tool.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** A3 结构检查工具模型，不代表 A4 的逐事实证据门禁。 */
public final class StructureFactCheckModels {
    private StructureFactCheckModels() {
    }

    public record Input(
            @NotNull @Positive Long gapArtifactId,
            @NotNull @Positive Long draftArtifactId,
            @NotNull @Min(0) @Max(100) Integer gapScore,
            @NotNull @Valid ResumeDraftModels.Draft draft
    ) {
    }

    public record Report(
            @NotNull Boolean passed,
            @NotNull @Size(min = 1, max = 20)
            List<@NotBlank @Size(max = 80) String> checks,
            @NotBlank @Size(max = 500) String scopeNote
    ) {
        public Report {
            checks = checks == null ? null : List.copyOf(checks);
        }
    }
}
