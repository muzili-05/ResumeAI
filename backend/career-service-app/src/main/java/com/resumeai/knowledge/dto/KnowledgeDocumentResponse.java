package com.resumeai.knowledge.dto;

import com.resumeai.knowledge.entity.KnowledgeDocumentEntity;
import com.resumeai.knowledge.model.KnowledgeStatus;

import java.time.LocalDateTime;

/** 知识库文档的对外信息，不含全文。 */
public record KnowledgeDocumentResponse(
        Long id,
        String filename,
        Long fileSize,
        KnowledgeStatus status,
        Integer chunkCount,
        String errorMessage,
        LocalDateTime createTime
) {
    /** 从实体转换。 */
    public static KnowledgeDocumentResponse from(KnowledgeDocumentEntity entity) {
        return new KnowledgeDocumentResponse(entity.getId(), entity.getFilename(), entity.getFileSize(),
                entity.getStatus(), entity.getChunkCount(), entity.getErrorMessage(), entity.getCreateTime());
    }
}
