package com.resumeai.agent.tool;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 自描述的工具产物。
 *
 * <p>{@code artifactVersion} 表示数据库产物版本；这里的 tool/schemaVersion 表示
 * 产生内容时实际执行的协议版本，两者不能混为一谈。</p>
 */
public record ToolArtifactEnvelope<T>(
        @NotBlank String toolName,
        @NotBlank String toolVersion,
        @NotBlank String inputSchema,
        @NotBlank String outputSchema,
        @NotBlank String schemaVersion,
        @NotNull @Size(max = 10) List<@NotNull @Positive Long> inputArtifactIds,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String inputHash,
        @Pattern(regexp = "rv_[0-9a-f]{64}") String resumeContentVersion,
        @Pattern(regexp = "jdv_[0-9a-f]{64}") String jdContentVersion,
        @NotNull @Valid T data
) {
    public ToolArtifactEnvelope {
        inputArtifactIds = inputArtifactIds == null ? null : List.copyOf(inputArtifactIds);
    }
}
