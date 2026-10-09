package com.resumeai.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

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

    /** 发送给外部模型前脱敏的个人信息数量（只记类型与数量）。 */
    public void piiMasked(String useCase, String type, int count) {
        Counter.builder("resumeai.ai.input.pii_masked")
                .description("Personal data items masked before calling external model")
                .tag("use_case", safe(useCase))
                .tag("type", safe(type))
                .register(registry)
                .increment(Math.max(0, count));
    }

    /** 用户输入命中提示注入特征（只记录不拦截）。 */
    public void promptInjectionSuspected(String useCase, String source) {
        Counter.builder("resumeai.ai.input.injection_suspected")
                .description("User inputs matching prompt injection patterns")
                .tag("use_case", safe(useCase))
                .tag("source", safe(source))
                .register(registry)
                .increment();
    }

    /** 模型生成内容中无法在原文溯源的数字或技术词数量（kind=number|technology）。 */
    public void unsupportedClaims(String useCase, String kind, int count) {
        Counter.builder("resumeai.ai.output.unsupported_claims")
                .description("Numbers or technologies in generated text not found in the source resume")
                .tag("use_case", safe(useCase))
                .tag("kind", safe(kind))
                .register(registry)
                .increment(Math.max(0, count));
    }

    /** 业务服务调用 AI 服务的结果：success、busy（并发已满）、timeout、failed。 */
    public void aiClientCall(String endpoint, String result, long latencyMs) {
        Counter.builder("resumeai.ai.client.calls")
                .description("career-service calls to career-ai-service")
                .tag("endpoint", safe(endpoint))
                .tag("result", safe(result))
                .register(registry)
                .increment();
        Timer.builder("resumeai.ai.client.latency")
                .description("career-service to career-ai-service latency")
                .tag("endpoint", safe(endpoint))
                .register(registry)
                .record(Duration.ofMillis(Math.max(0, latencyMs)));
    }

    /** 正在进行中的 AI 服务调用数。 */
    public void aiClientInFlight(Supplier<Number> inFlight) {
        Gauge.builder("resumeai.ai.client.inflight", inFlight)
                .description("In-flight career-service calls to career-ai-service")
                .register(registry);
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
