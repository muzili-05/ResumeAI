package com.resumeai.outbox.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.messaging.AgentJobReadyMessage;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.outbox.model.OutboxStatus;
import com.resumeai.outbox.service.OutboxService;
import com.resumeai.resume.messaging.ResumeParsingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;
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
        entity.setPayloadJson(toJson(new ResumeParsingMessage(resumeId)));
        entity.setStatus(OutboxStatus.PENDING.name());
        entity.setAttemptCount(0);
        entity.setNextAttemptTime(now);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        if (mapper.insert(entity) != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "创建简历解析事件失败");
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueAgentJobReady(
            Long jobId,
            Long runId,
            Integer runVersion
    ) {
        AgentJobReadyMessage message = AgentJobReadyMessage.create(
                jobId,
                runId,
                runVersion
        );
        LocalDateTime now = LocalDateTime.now();
        OutboxEventEntity entity = new OutboxEventEntity();
        entity.setEventId(message.eventId());
        entity.setAggregateType("AGENT_RUN");
        entity.setAggregateId(runId);
        entity.setEventType(OutboxEventType.AGENT_JOB_READY.name());
        entity.setPayloadJson(toJson(message));
        entity.setStatus(OutboxStatus.PENDING.name());
        entity.setAttemptCount(0);
        entity.setNextAttemptTime(now);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);

        mapper.insertIdempotent(entity);
        /*
         * Connector/J 是否返回“受影响行”或“匹配行”可由连接参数改变，
         * 因而不能使用 insertIdempotent 的返回值区分首次写入和重复写入。
         * 事务内回读并比对完整不可变契约，既覆盖重试，也防止唯一键碰撞串单。
         */
        OutboxEventEntity existing = mapper.findByEventId(message.eventId());
        if (existing == null
                || !Objects.equals(entity.getAggregateType(), existing.getAggregateType())
                || !Objects.equals(entity.getAggregateId(), existing.getAggregateId())
                || !Objects.equals(entity.getEventType(), existing.getEventType())
                || !sameAgentMessage(message, existing.getPayloadJson())) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_ERROR,
                    "Agent 调度事件幂等键冲突"
            );
        }
    }

    private boolean sameAgentMessage(
            AgentJobReadyMessage expected,
            String payloadJson
    ) {
        try {
            AgentJobReadyMessage existing = objectMapper.readValue(
                    payloadJson,
                    AgentJobReadyMessage.class
            );
            existing.validate();
            return expected.equals(existing);
        } catch (Exception exception) {
            return false;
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
