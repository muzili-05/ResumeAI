package com.resumeai.outbox.service;

import com.resumeai.knowledge.service.KnowledgeSyncProcessor;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.resume.cache.ResumeCacheInvalidator;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeStatus;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OutboxTerminalFailureHandlerTest {
    private final ResumeMapper mapper = mock(ResumeMapper.class);
    private final ResumeCacheInvalidator invalidator = mock(ResumeCacheInvalidator.class);
    private final OutboxTerminalFailureHandler handler = new OutboxTerminalFailureHandler(
            mapper, invalidator, mock(KnowledgeSyncProcessor.class));

    @Test
    void shouldInvalidateOwnersCacheAfterUpdatingProcessingResume() {
        when(mapper.selectById(42L)).thenReturn(resume(ResumeStatus.PROCESSING));
        when(mapper.markProcessingFailed(eq(42L), any(), any())).thenReturn(1);

        handler.handle(event());

        var order = inOrder(mapper, invalidator);
        order.verify(mapper).markProcessingFailed(eq(42L), any(), any());
        order.verify(invalidator).evictDetailAfterCommit("alice", 42L);
    }

    @Test
    void shouldNotInvalidateWhenConcurrentUpdateWon() {
        when(mapper.selectById(42L)).thenReturn(resume(ResumeStatus.PROCESSING));
        when(mapper.markProcessingFailed(eq(42L), any(), any())).thenReturn(0);

        handler.handle(event());

        verifyNoInteractions(invalidator);
    }

    @Test
    void shouldIgnoreAlreadyCompletedResume() {
        when(mapper.selectById(42L)).thenReturn(resume(ResumeStatus.PARSED));

        handler.handle(event());

        verify(mapper, never()).markProcessingFailed(any(), any(), any());
        verifyNoInteractions(invalidator);
    }

    private ResumeEntity resume(ResumeStatus status) {
        ResumeEntity resume = new ResumeEntity();
        resume.setId(42L);
        resume.setOwnerUsername("alice");
        resume.setStatus(status.name());
        return resume;
    }

    private OutboxEventEntity event() {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setAggregateId(42L);
        event.setEventType(OutboxEventType.RESUME_PARSE_REQUESTED.name());
        return event;
    }
}
