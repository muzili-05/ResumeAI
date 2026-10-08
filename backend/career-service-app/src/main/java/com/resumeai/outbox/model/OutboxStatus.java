package com.resumeai.outbox.model;

/**
 * Outbox 事件状态。
 *
 * <p>PENDING 等待发布，PROCESSING 已被某实例认领，SENT 已获 RabbitMQ 确认，
 * FAILED 表示达到最大重试次数，需要人工检查。</p>
 */
public enum OutboxStatus {
    PENDING,
    PROCESSING,
    SENT,
    FAILED
}
