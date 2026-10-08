package com.resumeai;

import org.junit.jupiter.api.Test;
import org.springframework.util.ClassUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 业务服务只通过内部 HTTP 契约使用 AI 能力，类路径不应携带模型、RAG 或熔断实现。 */
class CareerServiceBoundaryTest {
    private static final List<String> AI_IMPLEMENTATION_CLASSES = List.of(
            "com.resumeai.analysis.service.AiCareerService",
            "com.resumeai.modelgateway.ModelGateway",
            "com.resumeai.modelgateway.deepseek.DeepSeekClient",
            "com.resumeai.rag.RagService",
            "com.resumeai.rag.RagProperties",
            "dev.langchain4j.model.embedding.EmbeddingModel",
            "io.github.resilience4j.circuitbreaker.CircuitBreaker"
    );

    @Test
    void businessClasspathExcludesAiImplementation() {
        assertThat(AI_IMPLEMENTATION_CLASSES)
                .filteredOn(name -> ClassUtils.isPresent(name, getClass().getClassLoader()))
                .isEmpty();
    }

    @Test
    void aiContractIsAvailable() {
        assertThat(ClassUtils.isPresent("com.resumeai.aicontract.AiContract", getClass().getClassLoader())).isTrue();
    }
}
