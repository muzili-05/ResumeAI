package com.resumeai.ops.dlq.service;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.observability.ResumeAiMetrics;
import com.resumeai.ops.dlq.config.DlqAdminProperties;
import com.resumeai.ops.dlq.entity.DlqOperationAuditEntity;
import com.resumeai.ops.dlq.mapper.DlqOperationAuditMapper;
import com.resumeai.ops.dlq.model.DlqMessageSummary;
import com.resumeai.ops.dlq.model.DlqOperationResponse;
import com.resumeai.ops.dlq.model.DlqQueueSummary;
import com.resumeai.ops.dlq.model.DlqTarget;
import com.resumeai.resume.config.ResumeRabbitProperties;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 受控 DLQ 运维服务。队列只能来自应用配置，消息正文不出队列，重放发布确认后才 ACK。
 */
@Service
@Slf4j
public class DlqAdminService {
    private static final String ACTION_REPLAY = "REPLAY";
    private static final String ACTION_DISCARD = "DISCARD";
    private static final String STATUS_SUCCEEDED = "SUCCEEDED";
    private static final String STATUS_FAILED = "FAILED";

    private final RabbitAdmin rabbitAdmin;
    private final RabbitTemplate rabbitTemplate;
    private final AgentDispatchProperties agentProperties;
    private final ResumeRabbitProperties resumeProperties;
    private final DlqAdminProperties adminProperties;
    private final DlqOperationAuditMapper auditMapper;
    private final ResumeAiMetrics metrics;

    public DlqAdminService(
            RabbitAdmin rabbitAdmin,
            RabbitTemplate rabbitTemplate,
            AgentDispatchProperties agentProperties,
            ResumeRabbitProperties resumeProperties,
            DlqAdminProperties adminProperties,
            DlqOperationAuditMapper auditMapper,
            ResumeAiMetrics metrics
    ) {
        this.rabbitAdmin = rabbitAdmin;
        this.rabbitTemplate = rabbitTemplate;
        this.agentProperties = agentProperties;
        this.resumeProperties = resumeProperties;
        this.adminProperties = adminProperties;
        this.auditMapper = auditMapper;
        this.metrics = metrics;
    }

    public List<DlqQueueSummary> queues() {
        return targets().stream().map(target -> {
            QueueInformation information = rabbitAdmin.getQueueInfo(target.queue());
            long messages = information == null ? 0 : information.getMessageCount();
            long consumers = information == null ? 0 : information.getConsumerCount();
            return new DlqQueueSummary(
                    target.queue(), target.exchange(), target.routingKey(), messages, consumers
            );
        }).toList();
    }

    public List<DlqMessageSummary> peek(String queue, int requestedLimit) {
        DlqTarget target = requireTarget(queue);
        int limit = Math.min(Math.max(requestedLimit, 1), adminProperties.getPeekLimit());
        try {
            return rabbitTemplate.execute(channel -> {
                List<DlqMessageSummary> result = new ArrayList<>();
                for (int index = 0; index < limit; index++) {
                    GetResponse response = channel.basicGet(target.queue(), false);
                    if (response == null) {
                        break;
                    }
                    result.add(summary(target.queue(), response));
                    channel.basicNack(response.getEnvelope().getDeliveryTag(), false, true);
                }
                return result;
            });
        } catch (Exception exception) {
            throw upstream("读取 DLQ 失败", exception);
        }
    }

    public DlqOperationResponse replay(String queue, int requestedLimit, String actor, String reason) {
        return operate(queue, requestedLimit, actor, reason, ACTION_REPLAY);
    }

    public DlqOperationResponse discard(String queue, int requestedLimit, String actor, String reason) {
        return operate(queue, requestedLimit, actor, reason, ACTION_DISCARD);
    }

    private DlqOperationResponse operate(
            String queue,
            int requestedLimit,
            String actor,
            String reason,
            String action
    ) {
        DlqTarget target = requireTarget(queue);
        int limit = Math.min(Math.max(requestedLimit, 1), adminProperties.getMaxBatch());
        String operationId = UUID.randomUUID().toString();
        int[] processed = {0};
        try {
            rabbitTemplate.execute(channel -> {
                if (ACTION_REPLAY.equals(action)) {
                    channel.confirmSelect();
                }
                for (int index = 0; index < limit; index++) {
                    GetResponse response = channel.basicGet(target.queue(), false);
                    if (response == null) {
                        break;
                    }
                    long deliveryTag = response.getEnvelope().getDeliveryTag();
                    try {
                        if (ACTION_REPLAY.equals(action)) {
                            AMQP.BasicProperties properties = response.getProps();
                            Map<String, Object> headers = properties.getHeaders() == null
                                    ? new java.util.HashMap<>()
                                    : new java.util.HashMap<>(properties.getHeaders());
                            headers.put("x-dlq-replayed-by", safe(actor));
                            headers.put("x-dlq-replayed-at", LocalDateTime.now().toString());
                            AMQP.BasicProperties replayProperties = properties.builder()
                                    .headers(headers)
                                    .build();
                            channel.basicPublish(
                                    target.exchange(), target.routingKey(), replayProperties, response.getBody()
                            );
                            if (!channel.waitForConfirms(adminProperties.getPublisherConfirmTimeoutMs())) {
                                throw new IllegalStateException("重放消息未获得 Broker Confirm");
                            }
                        }
                        channel.basicAck(deliveryTag, false);
                        processed[0]++;
                    } catch (Exception exception) {
                        channel.basicNack(deliveryTag, false, true);
                        throw exception;
                    }
                }
                return null;
            });
            audit(operationId, actor, queue, action, processed[0], STATUS_SUCCEEDED, reason);
            metrics.dlqOperation(queue, action, STATUS_SUCCEEDED);
            log.info("event=dlq_operation_succeeded operationId={} actor={} queue={} action={} count={}",
                    operationId, safe(actor), queue, action, processed[0]);
            return new DlqOperationResponse(operationId, queue, action, processed[0], STATUS_SUCCEEDED);
        } catch (Exception exception) {
            audit(operationId, actor, queue, action, processed[0], STATUS_FAILED, reason);
            metrics.dlqOperation(queue, action, STATUS_FAILED);
            log.warn("event=dlq_operation_failed operationId={} actor={} queue={} action={} count={}",
                    operationId, safe(actor), queue, action, processed[0]);
            throw upstream("DLQ 操作未完成，已处理 " + processed[0] + " 条", exception);
        }
    }

    private DlqTarget requireTarget(String queue) {
        return targets().stream()
                .filter(target -> Objects.equals(target.queue(), queue))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "不允许操作该死信队列"));
    }

    private List<DlqTarget> targets() {
        return List.of(
                new DlqTarget(
                        agentProperties.getDeadLetterQueue(),
                        agentProperties.getExchange(),
                        agentProperties.getRoutingKey()
                ),
                new DlqTarget(
                        resumeProperties.getDeadLetterQueue(),
                        resumeProperties.getExchange(),
                        resumeProperties.getRoutingKey()
                )
        );
    }

    private DlqMessageSummary summary(String queue, GetResponse response) {
        AMQP.BasicProperties properties = response.getProps();
        return new DlqMessageSummary(
                queue,
                properties.getMessageId(),
                properties.getContentType(),
                response.getBody() == null ? 0 : response.getBody().length,
                response.getEnvelope().isRedeliver(),
                sha256(response.getBody())
        );
    }

    private void audit(
            String operationId,
            String actor,
            String queue,
            String action,
            int count,
            String status,
            String reason
    ) {
        DlqOperationAuditEntity entity = new DlqOperationAuditEntity();
        entity.setOperationId(operationId);
        entity.setActor(safe(actor));
        entity.setQueueName(queue);
        entity.setAction(action);
        entity.setMessageCount(count);
        entity.setStatus(status);
        entity.setReason(reason == null ? null : safe(reason));
        entity.setCreatedAt(LocalDateTime.now());
        auditMapper.insertAudit(entity);
    }

    private BusinessException upstream(String message, Exception exception) {
        log.warn("event=dlq_upstream_failure reason={}", exception.getClass().getSimpleName());
        return new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, message);
    }

    private String sha256(byte[] payload) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(payload == null ? new byte[0] : payload);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            return HexFormat.of().formatHex(
                    Integer.toHexString(new String(payload == null ? new byte[0] : payload, StandardCharsets.UTF_8).hashCode())
                            .getBytes(StandardCharsets.UTF_8)
            );
        }
    }

    private String safe(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.length() > 200 ? value.substring(0, 200) : value;
    }
}
