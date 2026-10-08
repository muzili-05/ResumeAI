package com.resumeai.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * ResumeAI 业务指标入口。标签只使用有限枚举或业务类型，禁止写入用户原文和请求内容。
 */
@Component
public class ResumeAiMetrics {
    private final MeterRegistry registry;

    public ResumeAiMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void modelCall(String provider, String useCase, String result, long latencyMs) {
        Counter.builder("resumeai.ai.model.calls")
                .description("AI model gateway calls")
                .tag("provider", safe(provider))
                .tag("use_case", safe(useCase))
                .tag("result", safe(result))
                .register(registry)
                .increment();
        Timer.builder("resumeai.ai.model.latency")
                .description("AI model gateway latency")
                .tag("provider", safe(provider))
                .tag("use_case", safe(useCase))
                .register(registry)
                .record(Duration.ofMillis(Math.max(0, latencyMs)));
    }

    public void aiFallback(String useCase, String reason) {
        Counter.builder("resumeai.ai.fallbacks")
                .description("AI deterministic fallback executions")
                .tag("use_case", safe(useCase))
                .tag("reason", safe(reason))
                .register(registry)
                .increment();
    }

    public void ragSearch(String result, long latencyMs) {
        Counter.builder("resumeai.rag.searches")
                .description("RAG search requests")
                .tag("result", safe(result))
                .register(registry)
                .increment();
        Timer.builder("resumeai.rag.latency")
                .description("RAG search latency")
                .register(registry)
                .record(Duration.ofMillis(Math.max(0, latencyMs)));
    }

    public void sseRequest(String status) {
        Counter.builder("resumeai.sse.requests")
                .description("SSE interview requests")
                .tag("status", safe(status))
                .register(registry)
                .increment();
    }

    public void dlqOperation(String queue, String action, String result) {
        Counter.builder("resumeai.rabbit.dlq.operations")
                .description("RabbitMQ dead-letter queue operations")
                .tag("queue", safe(queue))
                .tag("action", safe(action))
                .tag("result", safe(result))
                .register(registry)
                .increment();
    }

    private String safe(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.length() > 32 ? value.substring(0, 32) : value;
    }
}
