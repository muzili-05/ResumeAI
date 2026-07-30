package com.resumeai.agent.messaging;

import com.rabbitmq.client.Channel;
import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.agent.entity.AgentMessageConsumptionEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.mapper.AgentMessageConsumptionMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobStatus;
import com.resumeai.aijob.service.AiJobProcessOutcome;
import com.resumeai.aijob.service.AiJobProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentJobReadyConsumerTest {
    private AgentDispatchProperties properties;
    private AgentMessageConsumptionMapper consumptionMapper;
    private AgentRunMapper runMapper;
    private AiJobMapper jobMapper;
    private AiJobProcessor processor;
    private RabbitTemplate rabbitTemplate;
    private Channel channel;
    private AgentJobReadyConsumer consumer;
    private AgentJobReadyMessage payload;

    @BeforeEach
    void setUp() {
        properties = new AgentDispatchProperties();
        consumptionMapper = mock(AgentMessageConsumptionMapper.class);
        runMapper = mock(AgentRunMapper.class);
        jobMapper = mock(AiJobMapper.class);
        processor = mock(AiJobProcessor.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        channel = mock(Channel.class);
        consumer = new AgentJobReadyConsumer(
                properties,
                consumptionMapper,
                runMapper,
                jobMapper,
                processor,
                rabbitTemplate
        );
        payload = AgentJobReadyMessage.create(88L, 301L, 0);
    }

    @Test
    void shouldAckOnlyAfterCompletedCheckpoint() throws Exception {
        stubActiveGeneration(0);
        when(processor.process(88L))
                .thenReturn(AiJobProcessOutcome.COMPLETED);

        consumer.consume(payload, raw(7L, 0, payload.eventId()), channel);

        verify(consumptionMapper).markSucceeded(
                eq(payload.eventId()),
                eq(properties.getConsumerName()),
                any()
        );
        verify(channel).basicAck(7L, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldAckDurableDuplicateWithoutExecutingAgain() throws Exception {
        AgentMessageConsumptionEntity audit = new AgentMessageConsumptionEntity();
        audit.setStatus("SUCCEEDED");
        when(consumptionMapper.find(
                payload.eventId(),
                properties.getConsumerName()
        )).thenReturn(audit);

        consumer.consume(payload, raw(8L, 0, payload.eventId()), channel);

        verify(channel).basicAck(8L, false);
        verify(processor, never()).process(any());
    }

    @Test
    void shouldAckAnOldDispatchGenerationWithoutTouchingNewRun()
            throws Exception {
        stubActiveGeneration(1);

        consumer.consume(payload, raw(9L, 0, payload.eventId()), channel);

        verify(consumptionMapper).markSucceeded(
                eq(payload.eventId()),
                eq(properties.getConsumerName()),
                any()
        );
        verify(channel).basicAck(9L, false);
        verify(processor, never()).process(any());
    }

    @Test
    void shouldPublishDeferredWorkToRetryQueueBeforeAckingOriginal()
            throws Exception {
        stubActiveGeneration(0);
        when(processor.process(88L)).thenReturn(AiJobProcessOutcome.DEFERRED);
        completeRetryConfirm(true);

        consumer.consume(payload, raw(10L, 0, payload.eventId()), channel);

        verify(rabbitTemplate).convertAndSend(
                eq(properties.getRetryExchange()),
                eq(properties.getRetryRoutingKey()),
                eq(payload),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        verify(consumptionMapper).markDeferred(
                eq(payload.eventId()),
                eq(properties.getConsumerName()),
                any(),
                any()
        );
        verify(channel).basicAck(10L, false);
    }

    @Test
    void shouldDeadLetterAfterFiniteConsumerAttempts() throws Exception {
        stubActiveGeneration(0);
        properties.setConsumerMaxAttempts(3);
        when(processor.process(88L)).thenReturn(AiJobProcessOutcome.DEFERRED);

        consumer.consume(payload, raw(11L, 2, payload.eventId()), channel);

        verify(consumptionMapper).markFailed(
                eq(payload.eventId()),
                eq(properties.getConsumerName()),
                any(),
                any()
        );
        verify(channel).basicReject(11L, false);
        verify(rabbitTemplate, never()).convertAndSend(
                any(String.class),
                any(String.class),
                any(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void shouldRequeueOriginalWhenRetryPublishIsNotConfirmed()
            throws Exception {
        stubActiveGeneration(0);
        when(processor.process(88L)).thenReturn(AiJobProcessOutcome.DEFERRED);
        completeRetryConfirm(false);

        consumer.consume(payload, raw(12L, 0, payload.eventId()), channel);

        verify(channel).basicNack(12L, false, true);
        verify(channel, never()).basicAck(12L, false);
        verify(consumptionMapper, never()).markDeferred(
                any(), any(), any(), any()
        );
    }

    @Test
    void shouldRejectTamperedBrokerIdentityWithoutDatabaseWrites()
            throws Exception {
        consumer.consume(payload, raw(13L, 0, "wrong-id"), channel);

        verify(channel).basicReject(13L, false);
        verify(consumptionMapper, never()).recordDelivery(
                any(), any(), any(), any(), any(), any()
        );
        verify(processor, never()).process(any());
    }

    private void stubActiveGeneration(int dispatchVersion) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setDispatchVersion(dispatchVersion);
        run.setStatus(AgentRunStatus.CREATED.name());
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setStatus(AiJobStatus.PENDING.name());
        when(runMapper.selectById(301L)).thenReturn(run);
        when(jobMapper.selectById(88L)).thenReturn(job);
    }

    private Message raw(long tag, int retries, String messageId) {
        MessageProperties messageProperties = new MessageProperties();
        messageProperties.setDeliveryTag(tag);
        messageProperties.setMessageId(messageId);
        if (retries > 0) {
            messageProperties.setHeader("x-agent-retry-count", retries);
        }
        return new Message(new byte[0], messageProperties);
    }

    private void completeRetryConfirm(boolean ack) {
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
                eq(properties.getRetryExchange()),
                eq(properties.getRetryRoutingKey()),
                eq(payload),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }
}
