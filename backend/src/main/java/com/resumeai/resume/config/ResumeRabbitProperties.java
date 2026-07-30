package com.resumeai.resume.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 简历解析 RabbitMQ 拓扑和发布确认参数。
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "resume.rabbit")
public class ResumeRabbitProperties {
    @NotBlank
    private String exchange = "resume.parsing.exchange";

    @NotBlank
    private String queue = "resume.parsing.queue";

    @NotBlank
    private String routingKey = "resume.parse";

    @NotBlank
    private String deadLetterExchange = "resume.parsing.dlx";

    @NotBlank
    private String deadLetterQueue = "resume.parsing.dead.queue";

    @NotBlank
    private String deadLetterRoutingKey = "resume.parse.dead";

    @Min(100)
    private long publisherConfirmTimeoutMs = 3_000;
}
