package com.resumeai.common.security;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 公网认证接口和高成本 AI 接口的固定窗口限流配置。 */
@Validated
@ConfigurationProperties(prefix = "security.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        @Min(1) int windowSeconds,
        @Min(1) int authMaxRequests,
        @Min(1) int aiMaxRequests,
        boolean failOpen
) {
}
