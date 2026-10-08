package com.resumeai.rag;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/** LangChain4j 负责 Embedding 适配，RAG 业务编排仍由项目自身控制。 */
@Configuration
public class LangChain4jRagConfig {

    @Bean
    @ConditionalOnProperty(prefix = "rag", name = "embedding-provider", havingValue = "ollama", matchIfMissing = true)
    EmbeddingModel ragEmbeddingModel(RagProperties properties) {
        return OllamaEmbeddingModel.builder()
                .baseUrl(properties.getEmbeddingBaseUrl())
                .modelName(properties.getEmbeddingModel())
                .timeout(Duration.ofMillis(properties.getEmbeddingTimeoutMs()))
                .maxRetries(0)
                .dimensions(properties.getEmbeddingDimension())
                .build();
    }
}
