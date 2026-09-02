package com.resumeai.outbox.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.messaging.AgentJobReadyMessage;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

/**
 * 处理达到最大投递次数的领域事件，让业务资源不会永久停留在 PROCESSING。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxTerminalFailureHandler {
    private final ResumeMapper resumeMapper;
    private final ResumeCacheService cacheService;
    private final AgentRunMapper runMapper;
    private final AiJobMapper aiJobMapper;
    private final ObjectMapper objectMapper;

    public void handle(OutboxEventEntity event) {
        if (OutboxEventType.RESUME_PARSE_REQUESTED.name().equals(
                event.getEventType()
        )) {
            handleResume(event);
            return;
        }
        if (OutboxEventType.AGENT_JOB_READY.name().equals(event.getEventType())) {
            handleAgent(event);
        }
    }

    private void handleResume(OutboxEventEntity event) {
        ResumeEntity resume = resumeMapper.selectById(event.getAggregateId());
        if (resume == null || !ResumeStatus.PROCESSING.name().equals(resume.getStatus())) {
            return;
        }
        String errorMessage = "解析任务多次发送失败，请稍后重新上传";
        if (resumeMapper.markProcessingFailed(resume.getId(), errorMessage, LocalDateTime.now()) > 0) {
            evictResumeAfterCommit(resume.getOwnerUsername(), resume.getId());
            log.error("event=outbox_terminal_failure eventId={} resumeId={}",
                    event.getEventId(), event.getAggregateId());
        }
    }

    private void handleAgent(OutboxEventEntity event) {
        AgentJobReadyMessage message;
        try {
            message = objectMapper.readValue(
                    event.getPayloadJson(),
                    AgentJobReadyMessage.class
            );
            message.validate();
        } catch (Exception exception) {
            log.error(
                    "event=agent_outbox_terminal_unresolved eventId={} reason=invalid_payload",
                    event.getEventId()
            );
            return;
        }
        if (!event.getEventId().equals(message.eventId())
                || !"AGENT_RUN".equals(event.getAggregateType())
                || !event.getAggregateId().equals(message.runId())) {
            log.error(
                    "event=agent_outbox_terminal_unresolved eventId={} reason=row_payload_mismatch",
                    event.getEventId()
            );
            return;
        }

        AgentRunEntity run = runMapper.findByIdForUpdate(message.runId());
        if (run == null
                || !message.jobId().equals(run.getAiJobId())
                || run.getDispatchVersion() == null
                || !message.runVersion().equals(run.getDispatchVersion())
                || !(AgentRunStatus.CREATED.name().equals(run.getStatus())
                || AgentRunStatus.RUNNING.name().equals(run.getStatus()))) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        if (aiJobMapper.failPendingDispatch(message.jobId(), now) != 1) {
            return;
        }
        if (runMapper.markActiveFailed(
                message.runId(),
                "AGENT_DISPATCH_PUBLISH_FAILED",
                "Agent 调度消息多次发布失败，请稍后重试",
                now
        ) != 1) {
            throw new IllegalStateException("Agent 调度发布失败终态收敛不完整");
        }
        log.error(
                "event=agent_outbox_terminal_failure eventId={} jobId={} runId={}",
                event.getEventId(),
                message.jobId(),
                message.runId()
        );
    }

    private void evictResumeAfterCommit(String ownerUsername, Long resumeId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cacheService.evictDetail(ownerUsername, resumeId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cacheService.evictDetail(ownerUsername, resumeId);
            }
        });
    }
}
