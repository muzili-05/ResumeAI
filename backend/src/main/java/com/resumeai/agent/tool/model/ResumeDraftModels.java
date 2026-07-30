package com.resumeai.agent.tool.model;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 候选简历草稿工具的强类型输入输出；事实引用门禁仍属于 A4。 */
public final class ResumeDraftModels {
    private ResumeDraftModels() {
    }

    public record Input(
            @NotNull @Positive Long resumeId,
            @NotBlank @Size(max = 20_000) String jobDescription,
            @NotNull @Positive Long gapArtifactId,
            @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
            @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion,
            @NotNull @Min(0) @Max(100) Integer evidenceScore
    ) {
    }

    public record Draft(
            @NotBlank @Size(max = 5_000) String optimizedSummary,
            @NotNull @Size(max = 50)
            List<@NotBlank @Size(max = 2_000) String> rewrittenHighlights,
            @NotNull @Size(max = 50)
            List<@NotBlank @Size(max = 2_000) String> suggestions,
            @NotBlank @Size(max = 40) String source,
            @NotNull @Min(0) @Max(100) Integer evidenceScore,
            @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
            @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion
    ) {
        public Draft {
            rewrittenHighlights = rewrittenHighlights == null
                    ? null
                    : List.copyOf(rewrittenHighlights);
            suggestions = suggestions == null ? null : List.copyOf(suggestions);
        }
    }
}
