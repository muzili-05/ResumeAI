package com.resumeai.agent.tool.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 简历证据提取工具的强类型输入与输出。 */
public final class ResumeEvidenceModels {
    private ResumeEvidenceModels() {
    }

    public record Input(
            @NotNull @Positive Long resumeId,
            @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sourceSha256,
            @NotBlank @Size(max = 50000) String resumeText
    ) {
    }

    public record EvidenceSet(
            @NotNull @Positive Long resumeId,
            @NotBlank @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sourceSha256,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid Evidence> evidence
    ) {
        public EvidenceSet {
            evidence = evidence == null ? null : List.copyOf(evidence);
        }
    }

    public record Evidence(
            @NotBlank @Pattern(regexp = "ev_[0-9a-f]{64}") String evidenceId,
            @NotNull EvidenceType evidenceType,
            @NotBlank @Size(max = 64) String sectionName,
            @NotBlank @Size(max = 1000) String sourceText,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sourceTextSha256,
            @NotNull @Min(0) Integer sourceStart,
            @NotNull @Min(1) Integer sourceEnd,
            @NotNull @Min(1) Integer lineStart,
            @NotNull @Min(1) Integer lineEnd,
            @Positive Integer sourcePage,
            @NotNull @Size(max = 40) List<@NotBlank @Size(max = 80) String> normalizedTerms,
            @NotNull @Size(max = 20) List<@NotBlank @Size(max = 40) String> numbers
    ) {
        public Evidence {
            normalizedTerms = normalizedTerms == null ? null : List.copyOf(normalizedTerms);
            numbers = numbers == null ? null : List.copyOf(numbers);
        }
    }

    public enum EvidenceType {
        SKILL,
        EXPERIENCE,
        PROJECT,
        EDUCATION,
        ACHIEVEMENT,
        STATEMENT
    }
}
