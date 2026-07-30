package com.resumeai.outbox.service;

import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.outbox.model.OutboxStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxFailureServiceTest {

    @Test
    void shouldNotifyDomainOnlyAfterTerminalStateWasPersisted() {
        OutboxEventMapper mapper = mock(OutboxEventMapper.class);
        OutboxTerminalFailureHandler handler = mock(OutboxTerminalFailureHandler.class);
        OutboxFailureService service = new OutboxFailureService(mapper, handler);
        OutboxEventEntity event = new OutboxEventEntity();
        event.setId(7L);
        LocalDateTime now = LocalDateTime.now();
        when(mapper.markPublishFailed(
                eq(7L), eq("claim"), eq(OutboxStatus.FAILED.name()),
                any(), eq("broker down"), eq(now)
        )).thenReturn(1);

        boolean updated = service.recordFailure(
                event,
                "claim",
                OutboxStatus.FAILED.name(),
                now.plusSeconds(1),
                "broker down",
                now,
                true
        );

        assertThat(updated).isTrue();
        verify(handler).handle(event);
    }

    @Test
    void shouldNotTouchDomainWhenClaimOwnershipWasLost() {
        OutboxEventMapper mapper = mock(OutboxEventMapper.class);
        OutboxTerminalFailureHandler handler = mock(OutboxTerminalFailureHandler.class);
        OutboxFailureService service = new OutboxFailureService(mapper, handler);
        OutboxEventEntity event = new OutboxEventEntity();
        event.setId(7L);

        boolean updated = service.recordFailure(
                event,
                "expired-claim",
                OutboxStatus.FAILED.name(),
                LocalDateTime.now(),
                "timeout",
                LocalDateTime.now(),
                true
        );

        assertThat(updated).isFalse();
        verify(handler, never()).handle(any());
    }
}
