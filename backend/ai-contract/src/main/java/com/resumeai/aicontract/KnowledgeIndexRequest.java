package com.resumeai.aicontract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 用户文档入库请求。
 *
 * @param documentId 文档编号，用来区分同名文件
 * @param owner 归属用户
 * @param title 文件名，检索结果里当来源显示
 * @param text 文档全文
 */
public record KnowledgeIndexRequest(
        @NotNull Long documentId,
        @NotBlank String owner,
        @NotBlank String title,
        @NotBlank String text
) {
}
