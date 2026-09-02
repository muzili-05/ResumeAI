package com.resumeai.observability;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.web.client.RestClient;

/**
 * 轻量外部依赖探针。探针失败返回 UNKNOWN，避免可选的 AI/RAG 依赖把应用误判为崩溃；
 * 具体是否阻断流量由 readiness 配置和业务降级策略决定。
 */
public class DependencyHealthIndicator implements HealthIndicator {
    private final RestClient client;
    private final String path;
    private final String dependency;

    public DependencyHealthIndicator(RestClient client, String path, String dependency) {
        this.client = client;
        this.path = path;
        this.dependency = dependency;
    }

    @Override
    public Health health() {
        try {
            client.get().uri(path).retrieve().toBodilessEntity();
            return Health.up().withDetail("dependency", dependency).build();
        } catch (Exception exception) {
            return Health.unknown()
                    .withDetail("dependency", dependency)
                    .withDetail("reason", exception.getClass().getSimpleName())
                    .build();
        }
    }
}
