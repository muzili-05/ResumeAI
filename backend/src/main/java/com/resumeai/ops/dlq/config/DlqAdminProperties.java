package com.resumeai.ops.dlq.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** DLQ 运维入口配置。默认关闭，避免部署后意外暴露消息管理能力。 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "ops.dlq")
public class DlqAdminProperties {
    private boolean enabled = false;
    private String adminToken = "";

    @Min(1)
    @Max(100)
    private int maxBatch = 20;

    @Min(1)
    @Max(100)
    private int peekLimit = 20;

    @Min(100)
    private long publisherConfirmTimeoutMs = 3_000;
}
