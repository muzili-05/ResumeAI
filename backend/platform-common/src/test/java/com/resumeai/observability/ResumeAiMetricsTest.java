package com.resumeai.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResumeAiMetricsTest {
    @Test
    void recordsBoundedBusinessMetricsWithoutUserContentLabels() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ResumeAiMetrics metrics = new ResumeAiMetrics(registry);

        metrics.modelCall("deepseek", "resume_parse", "success", 12);
        metrics.aiFallback("resume_parse", "provider_failure");
        metrics.ragSearch("hit", 8);
        metrics.sseRequest("accepted");
        metrics.dlqOperation("career.agent.dead.queue", "REPLAY", "SUCCEEDED");

        assertThat(registry.counter("resumeai.ai.model.calls",
                "provider", "deepseek", "use_case", "resume_parse", "result", "success").count())
                .isEqualTo(1);
        assertThat(registry.counter("resumeai.ai.fallbacks",
                "use_case", "resume_parse", "reason", "provider_failure").count())
                .isEqualTo(1);
        assertThat(registry.counter("resumeai.rabbit.dlq.operations",
                "queue", "career.agent.dead.queue", "action", "REPLAY", "result", "SUCCEEDED").count())
                .isEqualTo(1);
        assertThat(registry.getMeters()).allSatisfy(meter ->
                assertThat(meter.getId().getTags()).allMatch(tag ->
                        !tag.getValue().contains("resume text") && !tag.getValue().contains("jwt")));
    }
}
