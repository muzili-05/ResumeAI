package com.resumeai.aijob.service;

/**
 * 一次 Job 消费尝试的可确认结果。
 *
 * <p>RabbitMQ 消费者只能确认 {@link #COMPLETED} 或
 * {@link #ALREADY_CLAIMED}；{@link #DEFERRED} 必须进入有限重试，
 * 防止数据库瞬时故障被误当作业务成功。</p>
 */
public enum AiJobProcessOutcome {
    COMPLETED,
    ALREADY_CLAIMED,
    DEFERRED,
    DISABLED
}
