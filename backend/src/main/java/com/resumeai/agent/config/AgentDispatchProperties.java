package com.resumeai.agent.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Career Agent 调度传输配置。
 *
 * <p>{@link Mode#LOCAL} 保持 A4 的 JVM 事务后事件；{@link Mode#OUTBOX}
 * 在业务事务中写入可靠事件，由 Outbox Publisher 发送到 Agent 专用队列。</p>
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "career.agent.dispatch")
public class AgentDispatchProperties {

    public enum Mode {
        LOCAL,
        OUTBOX
    }

    @NotNull
    private Mode mode = Mode.LOCAL;

    private boolean consumerEnabled = false;

    @NotBlank
    private String consumerName = "career-agent-runtime-v1";

    @NotBlank
    private String consumerInstanceId = "local";

    @NotBlank
    private String exchange = "career.agent.exchange";

    @NotBlank
    private String queue = "career.agent.run.queue";

    @NotBlank
    private String routingKey = "agent.run.ready";

    @NotBlank
    private String deadLetterExchange = "career.agent.dlx";

    @NotBlank
    private String deadLetterQueue = "career.agent.dead.queue";

    @NotBlank
    private String deadLetterRoutingKey = "agent.dead";

    @NotBlank
    private String retryExchange = "career.agent.retry.exchange";

    @NotBlank
    private String retryQueue = "career.agent.retry.queue";

    @NotBlank
    private String retryRoutingKey = "agent.retry";

    @Min(1_000)
    private int consumerRetryDelayMs = 30_000;

    @Min(1)
    private int consumerMaxAttempts = 30;

    @Min(1_000)
    private long consumerShutdownTimeoutMs = 30_000;

    @Min(100)
    private long recoveryDelayMs = 2_000;

    @Min(100)
    private long publisherConfirmTimeoutMs = 3_000;
}
