package com.resumeai.outbox.service;

import com.fasterxml.jackson.core.JsonProcessingException;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 认领并发布 Outbox 事件。数据库记录是事实来源，MQ 发布采用至少一次语义。
 */
@Component
@ConditionalOnProperty(
        name = "outbox.publisher-enabled",
        havingValue = "true",
        matchIfMissing = true
)
@RequiredArgsConstructor
@Slf4j
public class OutboxPublisher {
    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxEventMapper mapper;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final ResumeRabbitProperties rabbitProperties;
    private final AgentDispatchProperties agentDispatchProperties;
    private final OutboxProperties properties;
    private final OutboxFailureService failureService;

    @Scheduled(fixedDelayString = "${outbox.dispatch-delay-ms:1000}")
    public void dispatch() {
        LocalDateTime now = LocalDateTime.now();
        int recovered = mapper.recoverStale(
                now.minus(Duration.ofMillis(properties.getStaleAfterMs())),
                now
        );
        if (recovered > 0) {
            log.warn("event=outbox_stale_recovered count={}", recovered);
        }

        String claimToken = UUID.randomUUID().toString();
        if (mapper.claimAvailable(claimToken, now, properties.getBatchSize()) == 0) {
            return;
        }
        List<OutboxEventEntity> events = mapper.findClaimed(claimToken);
        for (OutboxEventEntity event : events) {
            publishOne(event, claimToken);
        }
    }

    private void publishOne(OutboxEventEntity event, String claimToken) {
        try {
            OutboundMessage outbound = outbound(event);
            CorrelationData correlation = new CorrelationData(event.getEventId());
            rabbitTemplate.convertAndSend(
                    outbound.exchange(),
                    outbound.routingKey(),
                    outbound.payload(),
                    message -> {
                        message.getMessageProperties().setMessageId(event.getEventId());
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setHeader("eventType", event.getEventType());
                        message.getMessageProperties().setHeader(
                                "schemaVersion",
                                outbound.schemaVersion()
                        );
                        return message;
                    },
                    correlation
            );
            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(outbound.confirmTimeoutMs(), TimeUnit.MILLISECONDS);
            if (!confirm.isAck()) {
                throw new IllegalStateException("RabbitMQ 发布未确认: " + confirm.getReason());
            }
            if (correlation.getReturned() != null) {
                throw new IllegalStateException(
                        "RabbitMQ 消息无法路由: " + correlation.getReturned().getReplyText()
                );
            }
            if (mapper.markSent(event.getId(), claimToken, LocalDateTime.now()) != 1) {
                throw new IllegalStateException("Outbox 状态已变化，无法标记发送成功");
            }
            log.info("event=outbox_sent eventId={} eventType={} aggregateId={}",
                    event.getEventId(), event.getEventType(), event.getAggregateId());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            reschedule(event, claimToken, exception);
        } catch (Exception exception) {
            reschedule(event, claimToken, exception);
        }
    }

    private OutboundMessage outbound(
            OutboxEventEntity event
    ) throws JsonProcessingException {
        if (OutboxEventType.RESUME_PARSE_REQUESTED.name().equals(
                event.getEventType()
        )) {
            ResumeParsingMessage payload = objectMapper.readValue(
                    event.getPayloadJson(),
                    ResumeParsingMessage.class
            );
            return new OutboundMessage(
                    rabbitProperties.getExchange(),
                    rabbitProperties.getRoutingKey(),
                    payload,
                    "1.0.0",
                    rabbitProperties.getPublisherConfirmTimeoutMs()
            );
        }
        if (OutboxEventType.AGENT_JOB_READY.name().equals(event.getEventType())) {
            AgentJobReadyMessage payload = objectMapper.readValue(
                    event.getPayloadJson(),
                    AgentJobReadyMessage.class
            );
            payload.validate();
            if (!event.getEventId().equals(payload.eventId())
                    || !"AGENT_RUN".equals(event.getAggregateType())
                    || !event.getAggregateId().equals(payload.runId())) {
                throw new IllegalArgumentException(
                        "Agent Outbox 行与消息载荷不一致"
                );
            }
            return new OutboundMessage(
                    agentDispatchProperties.getExchange(),
                    agentDispatchProperties.getRoutingKey(),
                    payload,
                    payload.schemaVersion(),
                    agentDispatchProperties.getPublisherConfirmTimeoutMs()
            );
        }
        throw new IllegalArgumentException(
                "不支持的 Outbox 事件类型: " + event.getEventType()
        );
    }

    private void reschedule(OutboxEventEntity event, String claimToken, Exception exception) {
        int nextAttempt = event.getAttemptCount() + 1;
        boolean terminal = nextAttempt >= properties.getMaxAttempts();
        String status = terminal ? OutboxStatus.FAILED.name() : OutboxStatus.PENDING.name();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextTime = now.plus(Duration.ofMillis(backoffMs(event.getAttemptCount())));
        String error = abbreviate(exception.getMessage());
        failureService.recordFailure(
                event, claimToken, status, nextTime, error, now, terminal
        );
        log.warn("event=outbox_publish_failed eventId={} attempt={} terminal={} reason={}",
                event.getEventId(), nextAttempt, terminal, error);
    }

    private long backoffMs(int attemptCount) {
        int shift = Math.min(attemptCount, 20);
        long candidate;
        try {
            candidate = Math.multiplyExact(properties.getInitialBackoffMs(), 1L << shift);
        } catch (ArithmeticException exception) {
            candidate = properties.getMaxBackoffMs();
        }
        return Math.min(candidate, properties.getMaxBackoffMs());
    }

    private String abbreviate(String message) {
        String safe = message == null ? "unknown error" : message;
        return safe.length() <= MAX_ERROR_LENGTH ? safe : safe.substring(0, MAX_ERROR_LENGTH);
    }

    private record OutboundMessage(
            String exchange,
            String routingKey,
            Object payload,
            String schemaVersion,
            long confirmTimeoutMs
    ) {
    }
}
