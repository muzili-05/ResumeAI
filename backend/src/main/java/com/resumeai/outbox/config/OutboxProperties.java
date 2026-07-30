package com.resumeai.outbox.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.AssertTrue;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Outbox 认领、扫描和指数退避配置。
 *
 * <p>所有集合和等待时间都有上限，避免 RabbitMQ 故障时无限重试拖垮应用。</p>
 */
@Data
@Validated
@ConfigurationProperties(prefix = "outbox")
public class OutboxProperties {
    /** 单次最多认领的事件数。 */
    @Min(1)
    private int batchSize = 20;
    /** 两轮调度之间的最短间隔。 */
    @Min(100)
    private long dispatchDelayMs = 1_000;
    /** PROCESSING 超过该时间后视为发布进程中断。 */
    @Min(1_000)
    private long staleAfterMs = 60_000;
    /** 单个事件进入人工处理状态前的最大尝试次数。 */
    @Min(1)
    private int maxAttempts = 8;
    /** 第一次失败后的等待时间。 */
    @Min(100)
    private long initialBackoffMs = 1_000;
    /** 指数退避的最大等待时间。 */
    @Min(100)
    private long maxBackoffMs = 60_000;

    @AssertTrue(message = "outbox.initial-backoff-ms 不能大于 max-backoff-ms")
    public boolean isBackoffRangeValid() {
        return initialBackoffMs <= maxBackoffMs;
    }
}
