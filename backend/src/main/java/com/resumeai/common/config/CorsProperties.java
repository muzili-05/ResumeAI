package com.resumeai.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * CorsProperties 绑定并校验对应的外部配置项。
 */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(
        @DefaultValue({"http://localhost:5173", "http://127.0.0.1:5173"})
        List<String> allowedOrigins
) {
}
