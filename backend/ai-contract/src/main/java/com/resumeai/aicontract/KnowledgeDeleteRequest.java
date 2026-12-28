package com.resumeai.aicontract;

import jakarta.validation.constraints.NotNull;

/** 用户文档的向量删除请求。 */
public record KnowledgeDeleteRequest(@NotNull Long documentId) {
}
