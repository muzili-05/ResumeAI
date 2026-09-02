package com.resumeai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import com.resumeai.observability.ResumeAiMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.List;
import java.util.Map;

/**
 * 通过 Qdrant REST API 执行向量检索；默认使用 LangChain4j 适配的 Ollama
 * Embedding，非 Ollama 配置保留 OpenAI-compatible REST 回退。
 */
@Service
@Slf4j
public class QdrantRagService implements RagService {
    private final RestClient embeddingClient;
    private final RestClient qdrantClient;
    private final RagProperties properties;
    private final EmbeddingModel langChainEmbeddingModel;
    private final ResumeAiMetrics metrics;

    /** 保留简洁构造器，方便单元测试和离线工具使用。 */
    public QdrantRagService(RagProperties properties) {
        this(properties, null, null);
    }

    public QdrantRagService(RagProperties properties, ObjectProvider<EmbeddingModel> embeddingModelProvider) {
        this(properties, embeddingModelProvider, null);
    }

    @Autowired
    public QdrantRagService(
            RagProperties properties,
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            ResumeAiMetrics metrics
    ) {
        this.properties = properties;
        this.langChainEmbeddingModel = embeddingModelProvider == null ? null : embeddingModelProvider.getIfAvailable();
        this.metrics = metrics;
        this.embeddingClient = RestClient.builder().baseUrl(properties.getEmbeddingBaseUrl()).build();
        this.qdrantClient = RestClient.builder().baseUrl(properties.getQdrantUrl()).build();
    }

    @Override
    public List<RagSearchResult> search(String query, Integer topK) {
        long startedAt = System.currentTimeMillis();
        if (!properties.isEnabled() || query == null || query.isBlank()) {
            recordSearch("disabled_or_empty", startedAt);
            return List.of();
        }
        try {
            List<Double> vector = embed(query);
            JsonNode response = qdrantClient.post()
                    .uri("/collections/{collection}/points/search", properties.getCollection())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("vector", vector, "limit", topK == null ? properties.getTopK() : Math.min(topK, 20), "with_payload", true))
                    .retrieve().body(JsonNode.class);
            List<RagSearchResult> results = new ArrayList<>();
            if (response != null && response.path("result").isArray()) {
                for (JsonNode item : response.path("result")) {
                    JsonNode payload = item.path("payload");
                    results.add(new RagSearchResult(item.path("id").asText(), item.path("score").asDouble(),
                            payload.path("content").asText(""), payload.path("source").asText("")));
                }
            }
            recordSearch(results.isEmpty() ? "empty" : "hit", startedAt);
            return results;
        } catch (Exception exception) {
            recordSearch("error", startedAt);
            log.warn("event=rag_search_unavailable reason={}", exception.getClass().getSimpleName());
            return List.of();
        }
    }

    private void recordSearch(String result, long startedAt) {
        if (metrics != null) {
            metrics.ragSearch(result, Math.max(0, System.currentTimeMillis() - startedAt));
        }
    }

    /** 将知识片段向量化并幂等写入 Qdrant；同一 source+content 会得到同一个 point id。 */
    public int indexDocuments(List<RagDocument> documents) {
        if (!properties.isEnabled() || documents == null || documents.isEmpty()) return 0;
        ensureCollection();
        List<RagDocument> validDocuments = documents.stream()
                .filter(document -> document != null && document.content() != null && !document.content().isBlank())
                .toList();
        if (validDocuments.isEmpty()) return 0;

        List<List<Double>> vectors;
        if ("ollama".equalsIgnoreCase(properties.getEmbeddingProvider()) && langChainEmbeddingModel != null) {
            var response = langChainEmbeddingModel.embedAll(validDocuments.stream()
                    .map(document -> TextSegment.from(document.content()))
                    .toList());
            if (response == null || response.content() == null || response.content().size() != validDocuments.size()) {
                throw new IllegalStateException("LangChain4j batch embedding response is incomplete");
            }
            vectors = response.content().stream().map(this::toVector).toList();
        } else {
            vectors = validDocuments.stream().map(document -> embed(document.content())).toList();
        }

        List<Map<String, Object>> points = new ArrayList<>();
        for (int index = 0; index < validDocuments.size(); index++) {
            RagDocument document = validDocuments.get(index);
            points.add(Map.of(
                    "id", UUID.nameUUIDFromBytes((document.source() + "\n" + document.content()).getBytes(StandardCharsets.UTF_8)).toString(),
                    "vector", vectors.get(index),
                    "payload", Map.of("source", document.source(), "content", document.content())
            ));
        }
        qdrantClient.put().uri("/collections/{collection}/points?wait=true", properties.getCollection())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("points", points)).retrieve().toBodilessEntity();
        return points.size();
    }

    private void ensureCollection() {
        try {
            qdrantClient.get().uri("/collections/{collection}", properties.getCollection()).retrieve().toBodilessEntity();
        } catch (Exception missing) {
            qdrantClient.put().uri("/collections/{collection}", properties.getCollection())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("vectors", Map.of("size", properties.getEmbeddingDimension(), "distance", "Cosine")))
                    .retrieve().toBodilessEntity();
        }
    }

    private List<Double> embed(String text) {
        boolean ollama = "ollama".equalsIgnoreCase(properties.getEmbeddingProvider());
        if (ollama && langChainEmbeddingModel != null) {
            var response = langChainEmbeddingModel.embed(text);
            Embedding embedding = response == null ? null : response.content();
            if (embedding == null) {
                throw new IllegalStateException("LangChain4j embedding response is empty");
            }
            return toVector(embedding);
        }
        String path = ollama ? "/api/embed" : "/v1/embeddings";
        var request = embeddingClient.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", properties.getEmbeddingModel(), "input", text));
        if (properties.getEmbeddingApiKey() != null && !properties.getEmbeddingApiKey().isBlank()) {
            request = request.header("Authorization", "Bearer " + properties.getEmbeddingApiKey());
        }
        JsonNode response = request.retrieve().body(JsonNode.class);
        List<Double> vector = new ArrayList<>();
        JsonNode embedding = response == null ? null
                : (ollama ? response.at("/embeddings/0") : response.at("/data/0/embedding"));
        if (embedding != null && embedding.isArray()) {
            embedding.forEach(node -> vector.add(node.asDouble()));
        }
        if (vector.size() != properties.getEmbeddingDimension()) {
            throw new IllegalStateException("embedding dimension mismatch");
        }
        return vector;
    }

    private List<Double> toVector(Embedding embedding) {
        if (embedding == null) {
            throw new IllegalStateException("embedding item is empty");
        }
        List<Double> vector = new ArrayList<>();
        for (double value : embedding.vectorAsDoubleArray()) {
            vector.add(value);
        }
        if (vector.size() != properties.getEmbeddingDimension()) {
            throw new IllegalStateException("embedding dimension mismatch");
        }
        return vector;
    }
}
