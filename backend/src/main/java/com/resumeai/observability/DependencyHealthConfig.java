package com.resumeai.observability;

import com.resumeai.rag.RagProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** 为 Actuator 提供 Qdrant、Ollama 和 DeepSeek 的非侵入式可用性信息。 */
@Configuration
public class DependencyHealthConfig {
    @Bean(name = "qdrantHealthIndicator")
    @ConditionalOnProperty(prefix = "rag", name = "enabled", havingValue = "true")
    HealthIndicator qdrantHealthIndicator(RagProperties properties) {
        return new DependencyHealthIndicator(
                client(properties.getQdrantUrl()),
                "/collections/" + properties.getCollection(),
                "qdrant"
        );
    }

    @Bean(name = "ollamaHealthIndicator")
    @ConditionalOnProperty(prefix = "rag", name = "enabled", havingValue = "true")
    HealthIndicator ollamaHealthIndicator(RagProperties properties) {
        return new DependencyHealthIndicator(
                client(properties.getEmbeddingBaseUrl()),
                "/api/tags",
                "ollama"
        );
    }

    @Bean(name = "deepSeekHealthIndicator")
    HealthIndicator deepSeekHealthIndicator(
            @Value("${deepseek.base-url:https://api.deepseek.com}") String baseUrl,
            @Value("${deepseek.api-key:}") String apiKey
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            return () -> org.springframework.boot.actuate.health.Health.unknown()
                    .withDetail("dependency", "deepseek")
                    .withDetail("configured", false)
                    .build();
        }
        RestClient restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(timeoutFactory())
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
        return new DependencyHealthIndicator(restClient, "/models", "deepseek");
    }

    private RestClient client(String baseUrl) {
        return RestClient.builder().baseUrl(baseUrl).requestFactory(timeoutFactory()).build();
    }

    private SimpleClientHttpRequestFactory timeoutFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(800));
        factory.setReadTimeout(Duration.ofMillis(1200));
        return factory;
    }
}
