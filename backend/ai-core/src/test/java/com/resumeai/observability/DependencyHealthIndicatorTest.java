package com.resumeai.observability;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyHealthIndicatorTest {
    @Test
    void unavailableDependencyIsReportedAsUnknownInsteadOfLeakingException() {
        RestClient client = RestClient.builder().baseUrl("http://127.0.0.1:1").build();

        var health = new DependencyHealthIndicator(client, "/health", "test-dependency").health();

        assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
        assertThat(health.getDetails()).containsEntry("dependency", "test-dependency");
        assertThat(health.getDetails()).containsKey("reason");
    }
}
