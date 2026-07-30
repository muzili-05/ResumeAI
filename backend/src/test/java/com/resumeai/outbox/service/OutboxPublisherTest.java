package com.resumeai.outbox.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.agent.messaging.AgentJobReadyMessage;
import com.resumeai.outbox.config.OutboxProperties;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.outbox.model.OutboxStatus;
import com.resumeai.resume.config.ResumeRabbitProperties;
import com.resumeai.resume.messaging.ResumeParsingMessage;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxPublisherTest {
    private final OutboxEventMapper mapper = mock(OutboxEventMapper.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final ResumeRabbitProperties rabbitProperties = new ResumeRabbitProperties();
    private final AgentDispatchProperties agentProperties =
            new AgentDispatchProperties();
    private final OutboxProperties properties = new OutboxProperties();
    private final OutboxFailureService failureService = mock(OutboxFailureService.class);
    private final OutboxPublisher publisher = new OutboxPublisher(
            mapper,
            rabbitTemplate,
            new ObjectMapper(),
            rabbitProperties,
            agentProperties,
            properties,
            failureService
    );

    @Test
    void shouldClaimPublishAndMarkSentAfterBrokerAck() {
        OutboxEventEntity event = event(0);
        when(mapper.claimAvailable(any(), any(), eq(properties.getBatchSize()))).thenReturn(1);
        when(mapper.findClaimed(any())).thenReturn(List.of(event));
        when(mapper.markSent(eq(event.getId()), any(), any())).thenReturn(1);
        completeConfirm(true);

        publisher.dispatch();

        verify(rabbitTemplate).convertAndSend(
                eq(rabbitProperties.getExchange()),
                eq(rabbitProperties.getRoutingKey()),
                eq(new ResumeParsingMessage(42L)),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(mapper).markSent(eq(event.getId()), any(), any());
        verify(failureService, never()).recordFailure(
                any(), any(), any(), any(), any(), any(), anyBoolean()
        );
    }

    @Test
    void shouldRescheduleWithBackoffWhenBrokerRejects() {
        OutboxEventEntity event = event(0);
        when(mapper.claimAvailable(any(), any(), eq(properties.getBatchSize()))).thenReturn(1);
        when(mapper.findClaimed(any())).thenReturn(List.of(event));
        completeConfirm(false);

        publisher.dispatch();

        verify(failureService).recordFailure(
                eq(event), any(), eq(OutboxStatus.PENDING.name()),
                any(), any(), any(), eq(false)
        );
        verify(mapper, never()).markSent(any(), any(), any());
    }

    @Test
    void shouldMoveToFailedAndNotifyDomainAfterMaximumAttempts() {
        properties.setMaxAttempts(2);
        OutboxEventEntity event = event(1);
        when(mapper.claimAvailable(any(), any(), eq(properties.getBatchSize()))).thenReturn(1);
        when(mapper.findClaimed(any())).thenReturn(List.of(event));
        completeConfirm(false);

        publisher.dispatch();

        verify(failureService).recordFailure(
                eq(event), any(), eq(OutboxStatus.FAILED.name()),
                any(), any(), any(), eq(true)
        );
    }

    @Test
    void shouldRouteValidatedAgentMessageToTheDedicatedExchange() throws Exception {
        AgentJobReadyMessage message = AgentJobReadyMessage.create(88L, 301L, 4);
        OutboxEventEntity event = agentEvent(message);
        when(mapper.claimAvailable(any(), any(), eq(properties.getBatchSize()))).thenReturn(1);
        when(mapper.findClaimed(any())).thenReturn(List.of(event));
        when(mapper.markSent(eq(event.getId()), any(), any())).thenReturn(1);
        completeAgentConfirm(true);

        publisher.dispatch();

        verify(rabbitTemplate).convertAndSend(
                eq(agentProperties.getExchange()),
                eq(agentProperties.getRoutingKey()),
                eq(message),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(mapper).markSent(eq(event.getId()), any(), any());
    }

    private void completeConfirm(boolean ack) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(ack, ack ? null : "broker rejected")
            );
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(rabbitProperties.getExchange()),
                eq(rabbitProperties.getRoutingKey()),
                any(ResumeParsingMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    private void completeAgentConfirm(boolean ack) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(
                            ack,
                            ack ? null : "broker rejected"
                    )
            );
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(agentProperties.getExchange()),
                eq(agentProperties.getRoutingKey()),
                any(AgentJobReadyMessage.class),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    private OutboxEventEntity event(int attempts) {
        LocalDateTime now = LocalDateTime.now();
        OutboxEventEntity event = new OutboxEventEntity();
        event.setId(7L);
        event.setEventId("9a94bbdc-2e4e-4ea0-a8c3-875111e69459");
        event.setAggregateType("RESUME");
        event.setAggregateId(42L);
        event.setEventType(OutboxEventType.RESUME_PARSE_REQUESTED.name());
        event.setPayloadJson("{\"resumeId\":42}");
        event.setStatus(OutboxStatus.PROCESSING.name());
        event.setAttemptCount(attempts);
        event.setNextAttemptTime(now);
        event.setCreateTime(now);
        event.setUpdateTime(now);
        return event;
    }

    private OutboxEventEntity agentEvent(
            AgentJobReadyMessage message
    ) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        OutboxEventEntity event = new OutboxEventEntity();
        event.setId(8L);
        event.setEventId(message.eventId());
        event.setAggregateType("AGENT_RUN");
        event.setAggregateId(message.runId());
        event.setEventType(OutboxEventType.AGENT_JOB_READY.name());
        event.setPayloadJson(new ObjectMapper().writeValueAsString(message));
        event.setStatus(OutboxStatus.PROCESSING.name());
        event.setAttemptCount(0);
        event.setNextAttemptTime(now);
        event.setCreateTime(now);
        event.setUpdateTime(now);
        return event;
    }
}
