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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * A5.2 Agent Runtime 消费入口。
 *
 * <p>业务检查点成功或消息已过期时手动 ACK；瞬时状态发布到延迟重试队列，
 * Confirm 成功后才 ACK 原消息；毒消息和耗尽消息拒绝进入 DLQ。</p>
 */
@Component
@ConditionalOnProperty(
        name = "career.agent.dispatch.consumer-enabled",
        havingValue = "true"
)
@RequiredArgsConstructor
@Slf4j
public class AgentJobReadyConsumer {
    private static final String RETRY_HEADER = "x-agent-retry-count";
    private static final int MAX_ERROR_LENGTH = 500;

    private final AgentDispatchProperties properties;
    private final AgentMessageConsumptionMapper consumptionMapper;
    private final AgentRunMapper runMapper;
    private final AiJobMapper jobMapper;
    private final AiJobProcessor processor;
    private final RabbitTemplate rabbitTemplate;

    @RabbitListener(
            queues = "${career.agent.dispatch.queue:career.agent.run.queue}",
            containerFactory = "agentManualAckContainerFactory"
    )
    public void consume(
            AgentJobReadyMessage payload,
            Message raw,
            Channel channel
    ) throws IOException {
        long tag = raw.getMessageProperties().getDeliveryTag();
        try {
            payload.validate();
            if (!Objects.equals(
                    payload.eventId(),
                    raw.getMessageProperties().getMessageId()
            )) {
                throw new IllegalArgumentException(
                        "RabbitMQ messageId 与 Agent 事件不一致"
                );
            }
        } catch (Exception exception) {
            log.warn("event=agent_message_rejected reason=invalid_contract");
            channel.basicReject(tag, false);
            return;
        }

        String consumer = properties.getConsumerName();
        LocalDateTime now = LocalDateTime.now();
        consumptionMapper.recordDelivery(
                payload.eventId(),
                consumer,
                payload.jobId(),
                payload.runId(),
                payload.runVersion(),
                now
        );
        AgentMessageConsumptionEntity audit = consumptionMapper.find(
                payload.eventId(),
                consumer
        );
        if (audit != null && "SUCCEEDED".equals(audit.getStatus())) {
            channel.basicAck(tag, false);
            logAck(payload, "durable_duplicate");
            return;
        }

        if (isStaleOrTerminal(payload)) {
            succeed(payload, consumer);
            channel.basicAck(tag, false);
            logAck(payload, "stale_or_terminal");
            return;
        }

        AiJobProcessOutcome outcome = processor.process(payload.jobId());
        if (outcome == AiJobProcessOutcome.COMPLETED
                || (outcome == AiJobProcessOutcome.ALREADY_CLAIMED
                && isStaleOrTerminal(payload))) {
            succeed(payload, consumer);
            channel.basicAck(tag, false);
            logAck(payload, "checkpoint_persisted");
            return;
        }
        deferOrDeadLetter(payload, raw, channel, tag, consumer, outcome);
    }

    private boolean isStaleOrTerminal(AgentJobReadyMessage payload) {
        AgentRunEntity run = runMapper.selectById(payload.runId());
        AiJobEntity job = jobMapper.selectById(payload.jobId());
        if (run == null || job == null
                || !Objects.equals(run.getAiJobId(), payload.jobId())
                || run.getDispatchVersion() == null
                || !Objects.equals(
                        run.getDispatchVersion(),
                        payload.runVersion()
                )) {
            return true;
        }
        return AgentRunStatus.SUCCEEDED.name().equals(run.getStatus())
                || AgentRunStatus.FAILED.name().equals(run.getStatus())
                || AgentRunStatus.CANCELLED.name().equals(run.getStatus())
                || AgentRunStatus.WAITING_HUMAN.name().equals(run.getStatus())
                || AiJobStatus.SUCCEEDED.name().equals(job.getStatus())
                || AiJobStatus.FAILED.name().equals(job.getStatus())
                || AiJobStatus.CANCELLED.name().equals(job.getStatus())
                || AiJobStatus.WAITING_HUMAN.name().equals(job.getStatus());
    }

    private void succeed(
            AgentJobReadyMessage payload,
            String consumer
    ) {
        consumptionMapper.markSucceeded(
                payload.eventId(),
                consumer,
                LocalDateTime.now()
        );
    }

    private void deferOrDeadLetter(
            AgentJobReadyMessage payload,
            Message raw,
            Channel channel,
            long tag,
            String consumer,
            AiJobProcessOutcome outcome
    ) throws IOException {
        int attempts = retryCount(raw) + 1;
        String error = abbreviate("Agent Job 暂不可执行: " + outcome);
        if (attempts >= properties.getConsumerMaxAttempts()) {
            consumptionMapper.markFailed(
                    payload.eventId(),
                    consumer,
                    error,
                    LocalDateTime.now()
            );
            channel.basicReject(tag, false);
            log.warn(
                    "event=agent_message_dead_lettered instanceId={} eventId={} jobId={} attempts={}",
                    properties.getConsumerInstanceId(),
                    payload.eventId(),
                    payload.jobId(),
                    attempts
            );
            return;
        }
        try {
            CorrelationData correlation = new CorrelationData(
                    UUID.randomUUID().toString()
            );
            rabbitTemplate.convertAndSend(
                    properties.getRetryExchange(),
                    properties.getRetryRoutingKey(),
                    payload,
                    message -> {
                        message.getMessageProperties().setMessageId(
                                payload.eventId()
                        );
                        message.getMessageProperties().setDeliveryMode(
                                MessageDeliveryMode.PERSISTENT
                        );
                        message.getMessageProperties().setHeader(
                                RETRY_HEADER,
                                attempts
                        );
                        return message;
                    },
                    correlation
            );
            var confirm = correlation.getFuture().get(
                    properties.getPublisherConfirmTimeoutMs(),
                    TimeUnit.MILLISECONDS
            );
            if (!confirm.isAck() || correlation.getReturned() != null) {
                throw new IllegalStateException("Agent 重试消息未确认");
            }
            consumptionMapper.markDeferred(
                    payload.eventId(),
                    consumer,
                    error,
                    LocalDateTime.now()
            );
            channel.basicAck(tag, false);
            log.info(
                    "event=agent_message_deferred instanceId={} eventId={} jobId={} attempts={}",
                    properties.getConsumerInstanceId(),
                    payload.eventId(),
                    payload.jobId(),
                    attempts
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            channel.basicNack(tag, false, true);
            log.warn(
                    "event=agent_retry_publish_failed instanceId={} eventId={} reason=interrupted",
                    properties.getConsumerInstanceId(),
                    payload.eventId()
            );
        } catch (Exception exception) {
            channel.basicNack(tag, false, true);
            log.warn(
                    "event=agent_retry_publish_failed instanceId={} eventId={} reason=unconfirmed",
                    properties.getConsumerInstanceId(),
                    payload.eventId()
            );
        }
    }

    private void logAck(AgentJobReadyMessage payload, String reason) {
        log.info(
                "event=agent_message_acked instanceId={} eventId={} jobId={} reason={}",
                properties.getConsumerInstanceId(),
                payload.eventId(),
                payload.jobId(),
                reason
        );
    }

    private int retryCount(Message raw) {
        Object value = raw.getMessageProperties().getHeaders().get(RETRY_HEADER);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private String abbreviate(String value) {
        return value.length() <= MAX_ERROR_LENGTH
                ? value
                : value.substring(0, MAX_ERROR_LENGTH);
    }
}
