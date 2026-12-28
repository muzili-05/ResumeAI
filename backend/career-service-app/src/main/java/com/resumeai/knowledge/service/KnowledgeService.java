package com.resumeai.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.resumeai.common.api.PageResponse;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.knowledge.dto.KnowledgeDocumentResponse;
import com.resumeai.knowledge.dto.KnowledgeUpload;
import com.resumeai.knowledge.entity.KnowledgeDocumentEntity;
import com.resumeai.knowledge.mapper.KnowledgeDocumentMapper;
import com.resumeai.knowledge.model.KnowledgeStatus;
import com.resumeai.outbox.service.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 知识库文档的上传、查询和删除。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KnowledgeService {
    private final KnowledgeDocumentMapper mapper;
    private final OutboxService outboxService;

    /** 保存文档，同一事务里写入同步事件，后台再做向量化。 */
    @Transactional
    public KnowledgeDocumentResponse create(KnowledgeUpload upload, String username) {
        LocalDateTime now = LocalDateTime.now();
        KnowledgeDocumentEntity entity = new KnowledgeDocumentEntity();
        entity.setOwnerUsername(username);
        entity.setFilename(upload.filename());
        entity.setFileSize(upload.fileSize());
        entity.setContent(upload.text());
        entity.setStatus(KnowledgeStatus.PROCESSING);
        entity.setChunkCount(0);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        mapper.insert(entity);
        outboxService.enqueueKnowledgeSync(entity.getId());
        log.info("知识库文档已上传：event=knowledge_uploaded documentId={} username={} fileSize={} textLength={}",
                entity.getId(), username, upload.fileSize(), upload.text().length());
        return KnowledgeDocumentResponse.from(entity);
    }

    /** 分页查询本人的文档，新的在前。 */
    public PageResponse<KnowledgeDocumentResponse> page(int page, int size, String username) {
        Page<KnowledgeDocumentEntity> result = mapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                        .select(KnowledgeDocumentEntity.class, column -> !"content".equals(column.getColumn()))
                        .eq(KnowledgeDocumentEntity::getOwnerUsername, username)
                        .orderByDesc(KnowledgeDocumentEntity::getId));
        return new PageResponse<>(
                result.getRecords().stream().map(KnowledgeDocumentResponse::from).toList(),
                result.getTotal(),
                result.getPages(),
                page,
                size
        );
    }

    /** 标记为删除中并写入同步事件；删除失败或卡住时可以再次调用。 */
    @Transactional
    public void delete(Long id, String username) {
        boolean owned = mapper.exists(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getId, id)
                .eq(KnowledgeDocumentEntity::getOwnerUsername, username));
        if (!owned) throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "文档不存在");
        if (mapper.markDeleting(id, LocalDateTime.now()) == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "文档正在处理，完成后才能删除");
        }
        outboxService.enqueueKnowledgeSync(id);
        log.info("知识库文档开始删除：event=knowledge_delete_requested documentId={} username={}", id, username);
    }
}
