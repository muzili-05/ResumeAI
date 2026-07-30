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

/** A4 逐条事实门禁的强类型输入输出。 */
public final class EvidenceFactCheckModels {
    private EvidenceFactCheckModels() {
    }

    public record Input(
            @NotNull @Positive Long evidenceArtifactId,
            @NotNull @Positive Long gapArtifactId,
            @NotNull @Positive Long draftArtifactId,
            @NotNull @Min(0) @Max(100) Integer gapScore,
            @NotNull @Valid ResumeEvidenceModels.EvidenceSet evidenceSet,
            @NotNull @Valid ResumeDraftModels.Draft draft,
            @NotNull @Size(max = 51)
            List<@NotNull @Valid Confirmation> confirmations
    ) {
        public Input {
            confirmations = confirmations == null
                    ? null
                    : List.copyOf(confirmations);
        }
    }

    /**
     * 由服务端从已回答的 human_confirmations 行构造，模型和浏览器不能直接
     * 注入到工具输入。
     */
    public record Confirmation(
            @NotNull @Positive Long confirmationId,
            @NotNull @Min(1) Integer version,
            @NotBlank @Pattern(regexp = "claim_[0-9a-f]{64}") String claimId,
            @NotNull ConfirmationDecision decision,
            @NotBlank @Size(max = 5_000) String attestedText,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String attestedTextSha256
    ) {
    }

    public record Report(
            @NotNull Boolean passed,
            @NotNull @Size(min = 1, max = 51)
            List<@NotNull @Valid ClaimReview> claimReviews,
            @NotNull @Valid SafeDraft safeDraft,
            @NotNull @Size(min = 1, max = 20)
            List<@NotBlank @Size(max = 80) String> checks,
            @NotBlank @Size(max = 500) String scopeNote
    ) {
        public Report {
            claimReviews = claimReviews == null
                    ? null
                    : List.copyOf(claimReviews);
            checks = checks == null ? null : List.copyOf(checks);
        }
    }

    public record ClaimReview(
            @NotBlank @Pattern(regexp = "claim_[0-9a-f]{64}") String claimId,
            @NotNull ClaimType claimType,
            @NotNull @Min(0) Integer claimIndex,
            @NotBlank @Size(max = 5_000) String text,
            @NotNull ClaimVerdict verdict,
            @NotNull @Size(max = 20)
            List<@Pattern(regexp = "ev_[0-9a-f]{64}") String> evidenceIds,
            @Positive Long confirmationId,
            @Min(1) Integer confirmationVersion,
            @NotBlank @Size(max = 80) String reasonCode
    ) {
        public ClaimReview {
            evidenceIds = evidenceIds == null ? null : List.copyOf(evidenceIds);
        }
    }

    /** 最终报告只允许读取这个已过滤视图，不能重新读取原始模型草稿。 */
    public record SafeDraft(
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
        public SafeDraft {
            rewrittenHighlights = rewrittenHighlights == null
                    ? null
                    : List.copyOf(rewrittenHighlights);
            suggestions = suggestions == null ? null : List.copyOf(suggestions);
        }
    }

    public enum ConfirmationDecision {
        CONFIRM,
        REMOVE
    }

    public enum ClaimType {
        SUMMARY,
        HIGHLIGHT
    }

    public enum ClaimVerdict {
        RESUME_SUPPORTED,
        USER_CONFIRMED,
        NEEDS_CONFIRMATION,
        REMOVED
    }
}
