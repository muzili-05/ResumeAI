package com.resumeai.outbox.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.outbox.model.OutboxStatus;
import com.resumeai.outbox.service.OutboxService;
import com.resumeai.resume.messaging.ResumeParsingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 将领域事件序列化并写入 MySQL，解决数据库提交成功但 MQ 消息丢失的问题。
 */
@Service
@RequiredArgsConstructor
public class OutboxServiceImpl implements OutboxService {
    private final OutboxEventMapper mapper;
    private final ObjectMapper objectMapper;

    @Override
    public void enqueueResumeParsing(Long resumeId) {
        LocalDateTime now = LocalDateTime.now();
        OutboxEventEntity entity = new OutboxEventEntity();
        entity.setEventId(UUID.randomUUID().toString());
        entity.setAggregateType("RESUME");
        entity.setAggregateId(resumeId);
        entity.setEventType(OutboxEventType.RESUME_PARSE_REQUESTED.name());
        entity.setPayloadJson(toJson(new ResumeParsingMessage(resumeId, RequestIdContext.current().orElse(null))));
        entity.setStatus(OutboxStatus.PENDING.name());
        entity.setAttemptCount(0);
        entity.setNextAttemptTime(now);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        if (mapper.insert(entity) != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "创建简历解析事件失败");
        }
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "序列化事件失败");
        }
    }
}
