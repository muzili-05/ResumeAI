package com.resumeai.outbox.service;

import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 在一个事务中记录发布失败，并在重试耗尽时同步更新对应业务资源。
 */
@Service
@RequiredArgsConstructor
public class OutboxFailureService {
    private final OutboxEventMapper mapper;
    private final OutboxTerminalFailureHandler terminalFailureHandler;

    @Transactional
    public boolean recordFailure(
            OutboxEventEntity event,
            String claimToken,
            String status,
            LocalDateTime nextAttemptTime,
            String error,
            LocalDateTime now,
            boolean terminal
    ) {
        int updated = mapper.markPublishFailed(
                event.getId(), claimToken, status, nextAttemptTime, error, now
        );
        if (updated == 1 && terminal) {
            terminalFailureHandler.handle(event);
        }
        return updated == 1;
    }
}
