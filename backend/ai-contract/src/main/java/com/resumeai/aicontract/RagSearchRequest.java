package com.resumeai.aicontract;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 内部知识库检索请求。
 *
 * @param query 检索文本
 * @param topK 返回条数，为空时由服务方使用默认值
 */
public record RagSearchRequest(
        @NotBlank @Size(max = 4000) String query,
        @Min(1) @Max(20) Integer topK
) {
}
