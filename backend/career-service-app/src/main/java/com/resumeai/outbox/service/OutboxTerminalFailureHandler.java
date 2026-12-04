package com.resumeai.outbox.service;

import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.resume.cache.ResumeCacheInvalidator;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 处理达到最大投递次数的领域事件，让业务资源不会永久停留在 PROCESSING。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxTerminalFailureHandler {
    private final ResumeMapper resumeMapper;
    private final ResumeCacheInvalidator cacheInvalidator;

    public void handle(OutboxEventEntity event) {
        if (OutboxEventType.RESUME_PARSE_REQUESTED.name().equals(
                event.getEventType()
        )) {
            handleResume(event);
            return;
        }
    }

    private void handleResume(OutboxEventEntity event) {
        ResumeEntity resume = resumeMapper.selectById(event.getAggregateId());
        if (resume == null || !ResumeStatus.PROCESSING.name().equals(resume.getStatus())) {
            return;
        }
        String errorMessage = "解析任务多次发送失败，请稍后重新上传";
        if (resumeMapper.markProcessingFailed(resume.getId(), errorMessage, LocalDateTime.now()) > 0) {
            cacheInvalidator.evictDetailAfterCommit(resume.getOwnerUsername(), resume.getId());
            log.error("Outbox 事件重试耗尽，简历标记为失败：event=outbox_terminal_failure eventId={} resumeId={}",
                    event.getEventId(), event.getAggregateId());
        }
    }
}
