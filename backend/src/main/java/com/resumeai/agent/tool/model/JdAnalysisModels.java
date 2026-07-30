package com.resumeai.agent.tool.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** JD 分析工具的强类型输入与输出。 */
public final class JdAnalysisModels {
    private JdAnalysisModels() {
    }

    public record Input(
            @NotBlank @Size(max = 20000) String jobDescription,
            @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion
    ) {
    }

    public record Profile(
            @NotBlank @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sourceSha256,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid Requirement> requirements
    ) {
        public Profile {
            requirements = requirements == null ? null : List.copyOf(requirements);
        }
    }

    public record Requirement(
            @NotBlank @Pattern(regexp = "jdr_[0-9a-f]{64}") String requirementId,
            @NotNull @Min(1) Integer order,
            @NotNull Category category,
            @NotBlank @Size(max = 1000) String text,
            @NotNull Priority priority,
            @NotNull @Min(0) Integer sourceStart,
            @NotNull @Min(1) Integer sourceEnd,
            @NotNull @Min(1) Integer lineStart,
            @NotNull @Min(1) Integer lineEnd,
            @NotNull @Size(max = 40) List<@NotBlank @Size(max = 80) String> normalizedTerms
    ) {
        public Requirement {
            normalizedTerms = normalizedTerms == null ? null : List.copyOf(normalizedTerms);
        }
    }

    public enum Category {
        TECHNICAL,
        EXPERIENCE,
        EDUCATION,
        RESPONSIBILITY,
        OTHER
    }

    public enum Priority {
        REQUIRED,
        PREFERRED,
        NORMAL
    }
}
