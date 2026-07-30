package com.resumeai.outbox.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.messaging.AgentJobReadyMessage;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.outbox.model.OutboxStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxServiceImplTest {

    @Test
    void shouldCreatePendingResumeEvent() {
        OutboxEventMapper mapper = mock(OutboxEventMapper.class);
        OutboxServiceImpl service = new OutboxServiceImpl(mapper, new ObjectMapper());
        ArgumentCaptor<OutboxEventEntity> captor =
                ArgumentCaptor.forClass(OutboxEventEntity.class);
        when(mapper.insert(org.mockito.ArgumentMatchers.any(OutboxEventEntity.class)))
                .thenReturn(1);

        service.enqueueResumeParsing(42L);

        verify(mapper).insert(captor.capture());
        OutboxEventEntity event = captor.getValue();
        assertThat(event.getEventId()).isNotBlank();
        assertThat(event.getAggregateType()).isEqualTo("RESUME");
        assertThat(event.getAggregateId()).isEqualTo(42L);
        assertThat(event.getEventType()).isEqualTo(OutboxEventType.RESUME_PARSE_REQUESTED.name());
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING.name());
        assertThat(event.getPayloadJson()).contains("\"resumeId\":42");
        assertThat(event.getNextAttemptTime()).isNotNull();
    }

    @Test
    void shouldCreateAndVerifyOneMinimalAgentEvent() throws Exception {
        OutboxEventMapper mapper = mock(OutboxEventMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        OutboxServiceImpl service = new OutboxServiceImpl(
                mapper,
                objectMapper
        );
        ArgumentCaptor<OutboxEventEntity> captor =
                ArgumentCaptor.forClass(OutboxEventEntity.class);
        AtomicReference<OutboxEventEntity> inserted = new AtomicReference<>();
        doAnswer(invocation -> {
            inserted.set(invocation.getArgument(0));
            return 1;
        }).when(mapper).insertIdempotent(any());
        when(mapper.findByEventId(any())).thenAnswer(invocation -> {
            return inserted.get();
        });

        service.enqueueAgentJobReady(88L, 301L, 4);

        verify(mapper).insertIdempotent(captor.capture());
        OutboxEventEntity event = captor.getValue();
        AgentJobReadyMessage payload = objectMapper.readValue(
                event.getPayloadJson(),
                AgentJobReadyMessage.class
        );
        assertThat(event.getEventId()).isEqualTo(payload.eventId());
        assertThat(event.getAggregateType()).isEqualTo("AGENT_RUN");
        assertThat(event.getAggregateId()).isEqualTo(301L);
        assertThat(payload.jobId()).isEqualTo(88L);
        assertThat(payload.runVersion()).isEqualTo(4);
        assertThat(event.getPayloadJson())
                .doesNotContain("token")
                .doesNotContain("resume")
                .doesNotContain("prompt");
    }

    @Test
    void shouldAcceptExactDuplicateAndRejectIdentityCollision()
            throws Exception {
        OutboxEventMapper mapper = mock(OutboxEventMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        OutboxServiceImpl service = new OutboxServiceImpl(
                mapper,
                objectMapper
        );
        AgentJobReadyMessage message =
                AgentJobReadyMessage.create(88L, 301L, 4);
        OutboxEventEntity exact = agentEvent(message, objectMapper);
        exact.setPayloadJson(
                objectMapper.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(message)
        );
        when(mapper.findByEventId(message.eventId())).thenReturn(exact);

        service.enqueueAgentJobReady(88L, 301L, 4);

        OutboxEventEntity collision = agentEvent(message, objectMapper);
        collision.setAggregateId(999L);
        when(mapper.findByEventId(message.eventId())).thenReturn(collision);

        assertThatThrownBy(() ->
                service.enqueueAgentJobReady(88L, 301L, 4)
        ).isInstanceOf(BusinessException.class)
                .hasMessageContaining("幂等键冲突");
    }

    private OutboxEventEntity agentEvent(
            AgentJobReadyMessage message,
            ObjectMapper objectMapper
    ) throws Exception {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setEventId(message.eventId());
        event.setAggregateType("AGENT_RUN");
        event.setAggregateId(message.runId());
        event.setEventType(OutboxEventType.AGENT_JOB_READY.name());
        event.setPayloadJson(objectMapper.writeValueAsString(message));
        return event;
    }
}
