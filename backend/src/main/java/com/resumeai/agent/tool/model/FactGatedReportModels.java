package com.resumeai.agent.tool.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** A4 最终报告组装契约：只接收事实门禁输出，不接收原始候选草稿。 */
public final class FactGatedReportModels {
    private FactGatedReportModels() {
    }

    public record Input(
            @NotNull @Positive Long gapArtifactId,
            @NotNull @Positive Long factCheckArtifactId,
            @NotNull @Size(max = 100)
            List<@NotBlank @Size(max = 1_000) String> matchedRequirements,
            @NotNull @Size(max = 100)
            List<@NotBlank @Size(max = 1_000) String> unconfirmedRequirements,
            @NotNull @Valid EvidenceFactCheckModels.Report factCheck
    ) {
        public Input {
            matchedRequirements = matchedRequirements == null
                    ? null
                    : List.copyOf(matchedRequirements);
            unconfirmedRequirements = unconfirmedRequirements == null
                    ? null
                    : List.copyOf(unconfirmedRequirements);
        }
    }

    public record Report(
            @NotNull @Min(0) @Max(100) Integer score,
            @NotNull @Size(max = 100)
            List<@NotBlank @Size(max = 1_000) String> matchedSkills,
            @NotNull @Size(max = 100)
            List<@NotBlank @Size(max = 1_000) String> missingSkills,
            @NotBlank @Size(max = 5_000) String optimizedSummary,
            @NotNull @Size(max = 50)
            List<@NotBlank @Size(max = 2_000) String> rewrittenHighlights,
            @NotNull @Size(max = 50)
            List<@NotBlank @Size(max = 2_000) String> suggestions,
            @NotBlank @Size(max = 40) String source,
            @NotNull @Valid @Size(min = 1, max = 51)
            List<EvidenceFactCheckModels.ClaimReview> claimReviews
    ) {
        public Report {
            matchedSkills = matchedSkills == null ? null : List.copyOf(matchedSkills);
            missingSkills = missingSkills == null ? null : List.copyOf(missingSkills);
            rewrittenHighlights = rewrittenHighlights == null
                    ? null
                    : List.copyOf(rewrittenHighlights);
            suggestions = suggestions == null ? null : List.copyOf(suggestions);
            claimReviews = claimReviews == null ? null : List.copyOf(claimReviews);
        }
    }
}
