package com.resumeai.agent.tool.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 差距分析工具的强类型输入、输出和保守结论。 */
public final class GapAnalysisModels {
    private GapAnalysisModels() {
    }

    public record Input(
            @NotNull @Positive Long jdProfileArtifactId,
            @NotNull @Positive Long evidenceArtifactId,
            @NotNull @Valid JdAnalysisModels.Profile jdProfile,
            @NotNull @Valid ResumeEvidenceModels.EvidenceSet evidenceSet
    ) {
    }

    public record GapReport(
            @NotNull @Positive Long jdProfileArtifactId,
            @NotNull @Positive Long evidenceArtifactId,
            @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion,
            @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
            @NotNull @Min(0) @Max(100) Integer score,
            @NotNull @Min(1) Integer totalRequirements,
            @NotNull @Min(0) Integer matchedCount,
            @NotNull @Min(0) Integer partialCount,
            @NotNull @Min(0) Integer unknownCount,
            @NotNull @Size(min = 1, max = 100) List<@NotNull @Valid Finding> findings
    ) {
        public GapReport {
            findings = findings == null ? null : List.copyOf(findings);
        }
    }

    public record Finding(
            @NotBlank @Pattern(regexp = "jdr_[0-9a-f]{64}") String requirementId,
            @NotBlank @Size(max = 1000) String requirementText,
            @NotNull EvidenceStatus status,
            @NotNull FollowUpAction action,
            @NotNull @Size(max = 20)
            List<@Pattern(regexp = "ev_[0-9a-f]{64}") String> evidenceIds,
            @NotNull @Size(max = 40) List<@NotBlank @Size(max = 80) String> matchedTerms,
            @NotNull @Size(max = 40) List<@NotBlank @Size(max = 80) String> missingTerms,
            @NotBlank @Size(max = 300) String reason,
            @Size(max = 500) String confirmationQuestion
    ) {
        public Finding {
            evidenceIds = evidenceIds == null ? null : List.copyOf(evidenceIds);
            matchedTerms = matchedTerms == null ? null : List.copyOf(matchedTerms);
            missingTerms = missingTerms == null ? null : List.copyOf(missingTerms);
        }
    }

    public enum EvidenceStatus {
        MATCHED,
        PARTIAL,
        UNKNOWN
    }

    public enum FollowUpAction {
        NONE,
        NEED_CONFIRMATION
    }
}
