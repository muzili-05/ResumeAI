package com.resumeai.agent.service.messaging;

import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.outbox.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AgentJobDispatchServiceTest {
    private AgentDispatchProperties properties;
    private OutboxService outboxService;
    private ApplicationEventPublisher eventPublisher;
    private AgentJobDispatchService service;

    @BeforeEach
    void setUp() {
        properties = new AgentDispatchProperties();
        outboxService = mock(OutboxService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new AgentJobDispatchService(
                properties,
                outboxService,
                eventPublisher
        );
    }

    @Test
    void shouldKeepA4LocalDispatchAsTheDefault() {
        service.request(88L, 301L, 4);

        verify(eventPublisher).publishEvent(new AiJobReadyEvent(88L));
        verify(outboxService, never()).enqueueAgentJobReady(
                88L,
                301L,
                4
        );
    }

    @Test
    void shouldWriteOutboxWithoutPublishingJvmEventInOutboxMode() {
        properties.setMode(AgentDispatchProperties.Mode.OUTBOX);

        service.request(88L, 301L, 4);

        verify(outboxService).enqueueAgentJobReady(88L, 301L, 4);
        verify(eventPublisher, never()).publishEvent(
                new AiJobReadyEvent(88L)
        );
    }
}
