package com.resumeai.knowledge.service;

import com.resumeai.aiclient.CareerAiGateway;
import com.resumeai.aicontract.KnowledgeIndexRequest;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.knowledge.entity.KnowledgeDocumentEntity;
import com.resumeai.knowledge.mapper.KnowledgeDocumentMapper;
import com.resumeai.knowledge.model.KnowledgeStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/** 按文档当前状态把它写入或移出向量库。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KnowledgeSyncProcessor {
    private final KnowledgeDocumentMapper mapper;
    private final CareerAiGateway aiGateway;

    /** 处理一条同步消息；已处理过的重复消息直接跳过。 */
    public void process(Long documentId) {
        KnowledgeDocumentEntity document = mapper.selectById(documentId);
        if (document == null) return;
        try {
            switch (document.getStatus()) {
                case PROCESSING -> index(document);
                case DELETING -> delete(documentId);
                default -> log.info("重复的知识库消息，跳过：documentId={} status={}", documentId, document.getStatus());
            }
        } catch (BusinessException exception) {
            markSyncFailed(documentId, exception.getMessage());
        }
    }

    /** 把处理中、删除中的文档改成对应的失败状态，让用户能看到并重新操作。 */
    public void markSyncFailed(Long documentId, String reason) {
        LocalDateTime now = LocalDateTime.now();
        int failed = mapper.changeStatus(documentId, KnowledgeStatus.PROCESSING, KnowledgeStatus.FAILED, 0,
                "处理失败：" + reason + "，请删除后重新上传", now)
                + mapper.changeStatus(documentId, KnowledgeStatus.DELETING, KnowledgeStatus.DELETE_FAILED, 0,
                "删除失败：" + reason + "，请再删除一次", now);
        log.warn("知识库同步失败：event=knowledge_sync_failed documentId={} updated={} reason={}",
                documentId, failed, reason);
    }

    /** 向量化并入库。 */
    private void index(KnowledgeDocumentEntity document) {
        long startedAt = System.currentTimeMillis();
        int chunks = aiGateway.indexKnowledge(new KnowledgeIndexRequest(
                document.getId(), document.getOwnerUsername(), document.getFilename(), document.getContent()));
        if (chunks == 0) {
            mapper.changeStatus(document.getId(), KnowledgeStatus.PROCESSING, KnowledgeStatus.FAILED, 0,
                    "文档里只有标题或链接，没有可检索的正文", LocalDateTime.now());
            return;
        }
        mapper.changeStatus(document.getId(), KnowledgeStatus.PROCESSING, KnowledgeStatus.READY, chunks,
                null, LocalDateTime.now());
        log.info("知识库文档已入库：event=knowledge_indexed documentId={} chunks={} elapsedMs={}",
                document.getId(), chunks, System.currentTimeMillis() - startedAt);
    }

    /** 先删向量再删行；反过来的话，向量没删掉时就没有记录可以重试了。 */
    private void delete(Long documentId) {
        aiGateway.deleteKnowledge(documentId);
        mapper.deleteById(documentId);
        log.info("知识库文档已删除：event=knowledge_deleted documentId={}", documentId);
    }
}
