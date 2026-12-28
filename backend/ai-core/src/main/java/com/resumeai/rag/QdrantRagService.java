package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.resumeai.observability.ResumeAiMetrics;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 通过 Qdrant REST API 执行向量检索；默认使用 LangChain4j 适配的 Ollama
 * Embedding，非 Ollama 配置保留 OpenAI-compatible REST 回退。
 */
@Service
@Slf4j
public class QdrantRagService implements RagService {
    private static final String MANAGED_BY = "resumeai-rag";
    private final RestClient embeddingClient;
    private final RestClient qdrantClient;
    private final RagProperties properties;
    private final EmbeddingModel langChainEmbeddingModel;
    private final ResumeAiMetrics metrics;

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
        this(properties, embeddingModelProvider == null ? null : embeddingModelProvider.getIfAvailable(), metrics,
                client(properties.getEmbeddingBaseUrl(), properties, properties.getEmbeddingTimeoutMs()),
                client(properties.getQdrantUrl(), properties, properties.getReadTimeoutMs()));
    }

    QdrantRagService(RagProperties properties, EmbeddingModel embeddingModel, ResumeAiMetrics metrics,
                     RestClient embeddingClient, RestClient qdrantClient) {
        this.properties = properties;
        this.langChainEmbeddingModel = embeddingModel;
        this.metrics = metrics;
        this.embeddingClient = embeddingClient;
        this.qdrantClient = qdrantClient;
    }

    @Override
    public List<RagSearchResult> search(String query, Integer topK, String owner) {
        long startedAt = System.currentTimeMillis();
        if (!properties.isEnabled() || query == null || query.isBlank()) {
            recordSearch("disabled_or_empty", startedAt);
            return List.of();
        }
        String normalizedQuery = query.trim();
        if (normalizedQuery.length() > properties.getQueryMaxLength()) {
            normalizedQuery = normalizedQuery.substring(0, properties.getQueryMaxLength());
        }
        int requestedLimit = topK == null ? properties.getTopK() : topK;
        requestedLimit = Math.max(1, Math.min(requestedLimit, properties.getMaxSearchK()));
        int candidateLimit = Math.min(properties.getMaxSearchK(), Math.max(requestedLimit, requestedLimit * 2));
        try {
            // 整段 JD 的向量会把多个主题平均掉，所以按行拆段，一次批量向量化、一次批量检索。
            List<String> segments = QuerySegments.split(normalizedQuery);
            List<Map<String, Object>> searches = embedTexts(segments).stream()
                    .map(vector -> Map.<String, Object>of(
                            "vector", vector,
                            "limit", candidateLimit,
                            "with_payload", true,
                            "filter", visibleTo(owner),
                            "score_threshold", properties.getMinScore()))
                    .toList();
            JsonNode response = qdrantClient.post()
                    .uri("/collections/{collection}/points/search/batch", properties.getCollection())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("searches", searches))
                    .retrieve().body(JsonNode.class);
            requireOk(response);
            JsonNode batches = response.path("result");
            if (!batches.isArray() || batches.size() != segments.size()) {
                throw new IllegalStateException("qdrant search response is incomplete");
            }
            List<List<RagSearchResult>> perSegment = new ArrayList<>(segments.size());
            for (JsonNode batch : batches) {
                perSegment.add(acceptedResults(batch, requestedLimit));
            }
            List<RagSearchResult> results = QuerySegments.merge(perSegment, requestedLimit);
            recordSearch(results.isEmpty() ? "empty" : "hit", startedAt);
            return results;
        } catch (Exception exception) {
            recordSearch("error", startedAt);
            log.warn("RAG 检索不可用：event=rag_search_unavailable reason={}", exception.getClass().getSimpleName());
            return List.of();
        }
    }

    /** 公共资料没有 owner 字段；其他人的资料必须在向量库里就过滤掉，取回来再筛会挤占名额。 */
    private Map<String, Object> visibleTo(String owner) {
        Map<String, Object> isPublic = Map.of("is_empty", Map.of("key", "owner"));
        if (owner == null) return Map.of("must", List.of(isPublic));
        return Map.of("should", List.of(isPublic, Map.of("key", "owner", "match", Map.of("value", owner))));
    }

    /** 解析一段查询的命中：跳过分数异常、低于阈值或正文为空的点，按来源和正文去重，最多保留 limit 条。 */
    private List<RagSearchResult> acceptedResults(JsonNode items, int limit) {
        if (!items.isArray()) {
            throw new IllegalStateException("qdrant search response is incomplete");
        }
        Map<String, RagSearchResult> uniqueResults = new LinkedHashMap<>();
        for (JsonNode item : items) {
            if (!item.path("score").isNumber()) continue;
            double score = item.path("score").asDouble();
            JsonNode payload = item.path("payload");
            String content = payload.path("content").asText("");
            String source = payload.path("source").asText("");
            String section = payload.path("section").asText("");
            String title = payload.path("title").asText(source);
            if (content.isBlank() || !Double.isFinite(score) || score < properties.getMinScore()) {
                continue;
            }
            uniqueResults.putIfAbsent(source + "\n" + content,
                    new RagSearchResult(item.path("id").asText(), score, content, title, section));
            if (uniqueResults.size() >= limit) break;
        }
        return List.copyOf(uniqueResults.values());
    }

    /** 记录一次检索的结果类别和耗时。 */
    private void recordSearch(String result, long startedAt) {
        if (metrics != null) {
            metrics.ragSearch(result, Math.max(0, System.currentTimeMillis() - startedAt));
        }
    }

    /**
     * 每个有版本的来源必须一次提供完整快照（从 0 开始连续的切片索引）。
     * 每批写入完成后才处理下一批，整源完成后才清理本应用标记的旧版本。
     * 无版本调用仅追加；历史无管理标记点保留，不能自动认定共享集合内旧点的归属。
     * 同一 JVM 串行导入；部署时仅允许一个实例开启知识导入，跨实例同步不在此处保证。
     */
    public synchronized int indexDocuments(List<RagDocument> documents) {
        if (!properties.isEnabled() || documents == null || documents.isEmpty()) return 0;
        Map<String, List<RagDocument>> sources = groupAndValidateDocuments(documents);
        if (sources.isEmpty()) return 0;

        ensureCollection();
        int indexed = 0;
        for (List<RagDocument> sourceDocuments : sources.values()) {
            for (int start = 0; start < sourceDocuments.size(); start += properties.getIngestBatchSize()) {
                int end = Math.min(sourceDocuments.size(), start + properties.getIngestBatchSize());
                List<RagDocument> batch = sourceDocuments.subList(start, end);
                List<List<Double>> vectors = embedTexts(batch.stream().map(this::embeddingText).toList());
                List<Map<String, Object>> points = new ArrayList<>(batch.size());
                for (int index = 0; index < batch.size(); index++) {
                    RagDocument document = batch.get(index);
                    String documentVersion = version(document);
                    String pointKey = document.source() + "\n" + documentVersion + "\n"
                            + document.chunkIndex() + "\n" + document.content();
                    Map<String, Object> payload = new LinkedHashMap<>(Map.of(
                            "managed_by", MANAGED_BY,
                            "source", document.source(),
                            "content", document.content(),
                            "section", document.section() == null ? "" : document.section(),
                            "chunk_index", document.chunkIndex(),
                            "document_version", documentVersion
                    ));
                    if (document.owner() != null) {
                        payload.put("owner", document.owner());
                        payload.put("title", document.title());
                    }
                    points.add(Map.of(
                            "id", UUID.nameUUIDFromBytes(pointKey.getBytes(StandardCharsets.UTF_8)).toString(),
                            "vector", vectors.get(index),
                            "payload", payload
                    ));
                }
                JsonNode response = qdrantClient.put()
                        .uri("/collections/{collection}/points?wait=true", properties.getCollection())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("points", points)).retrieve().body(JsonNode.class);
                requireCompleted(response);
                indexed += points.size();
            }
            deleteStaleVersions(sourceDocuments.get(0));
        }
        return indexed;
    }

    private Map<String, List<RagDocument>> groupAndValidateDocuments(List<RagDocument> documents) {
        if (properties.getIngestBatchSize() < 1) {
            throw new IllegalArgumentException("ingest batch size must be positive");
        }
        Map<String, List<RagDocument>> sources = new LinkedHashMap<>();
        for (RagDocument document : documents) {
            if (document == null) continue;
            if (document.content() == null || document.content().isBlank()) {
                if (!version(document).isBlank()) {
                    throw new IllegalArgumentException("versioned document contains an empty chunk");
                }
                continue;
            }
            if (document.source() == null || document.source().isBlank() || document.chunkIndex() < 0) {
                throw new IllegalArgumentException("document source or chunk index is invalid");
            }
            sources.computeIfAbsent(document.source(), ignored -> new ArrayList<>()).add(document);
        }
        for (List<RagDocument> sourceDocuments : sources.values()) {
            String version = version(sourceDocuments.get(0));
            var indices = new HashSet<Integer>();
            for (RagDocument document : sourceDocuments) {
                if (!version.equals(version(document))) {
                    throw new IllegalArgumentException("a source must contain exactly one document version");
                }
                if (!version.isBlank() && !indices.add(document.chunkIndex())) {
                    throw new IllegalArgumentException("versioned source contains duplicate chunk indices");
                }
            }
            if (!version.isBlank() && (Collections.min(indices) != 0
                    || Collections.max(indices) != sourceDocuments.size() - 1)) {
                throw new IllegalArgumentException("versioned source must contain a complete chunk sequence");
            }
        }
        return sources;
    }

    private String version(RagDocument document) {
        return document.documentVersion() == null ? "" : document.documentVersion();
    }

    private String embeddingText(RagDocument document) {
        return document.section() == null || document.section().isBlank()
                ? document.content() : document.section().trim() + "\n\n" + document.content();
    }

    /** 批量向量化，返回顺序与输入一致；入库和检索共用。 */
    private List<List<Double>> embedTexts(List<String> texts) {
        if ("ollama".equalsIgnoreCase(properties.getEmbeddingProvider()) && langChainEmbeddingModel != null) {
            var response = langChainEmbeddingModel.embedAll(texts.stream().map(TextSegment::from).toList());
            if (response == null || response.content() == null || response.content().size() != texts.size()) {
                throw new IllegalStateException("LangChain4j batch embedding response is incomplete");
            }
            return response.content().stream().map(this::toVector).toList();
        }
        return embedRest(texts);
    }

    private void deleteStaleVersions(RagDocument document) {
        if (version(document).isBlank()) return;
        deletePoints(Map.of(
                "must", sourceConditions(document.source()),
                "must_not", List.of(Map.of("key", "document_version", "match", Map.of("value", version(document))))
        ));
    }

    /** 与导入互斥：调用方超时后导入可能还在写，等它写完再删才不会留下残余片段。 */
    @Override
    public synchronized void deleteSource(String source) {
        try {
            deletePoints(Map.of("must", sourceConditions(source)));
        } catch (HttpClientErrorException.NotFound missing) {
            log.info("向量集合尚未创建，无需删除：event=rag_delete_skipped source={}", source);
        }
    }

    /** 只匹配本应用写入的指定来源。 */
    private List<Map<String, Object>> sourceConditions(String source) {
        return List.of(
                Map.of("key", "managed_by", "match", Map.of("value", MANAGED_BY)),
                Map.of("key", "source", "match", Map.of("value", source)));
    }

    /** 按条件删除片段，并确认已经生效。 */
    private void deletePoints(Map<String, Object> filter) {
        JsonNode response = qdrantClient.post()
                .uri("/collections/{collection}/points/delete?wait=true", properties.getCollection())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("filter", filter)).retrieve().body(JsonNode.class);
        requireCompleted(response);
    }

    private void ensureCollection() {
        try {
            JsonNode response = qdrantClient.get()
                    .uri("/collections/{collection}", properties.getCollection())
                    .retrieve().body(JsonNode.class);
            validateCollection(response);
        } catch (HttpClientErrorException.NotFound missing) {
            JsonNode created = qdrantClient.put().uri("/collections/{collection}", properties.getCollection())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("vectors", Map.of(
                            "size", properties.getEmbeddingDimension(),
                            "distance", "Cosine"
                    )))
                    .retrieve().body(JsonNode.class);
            requireOk(created);
            if (!created.path("result").isBoolean() || !created.path("result").asBoolean()) {
                throw new IllegalStateException("qdrant collection creation was not confirmed");
            }
            validateCollection(qdrantClient.get()
                    .uri("/collections/{collection}", properties.getCollection())
                    .retrieve().body(JsonNode.class));
        }
    }

    private void validateCollection(JsonNode response) {
        requireOk(response);
        JsonNode vectors = response.at("/result/config/params/vectors");
        if (!vectors.isObject() || !vectors.path("size").isIntegralNumber()
                || !vectors.path("size").canConvertToInt()) {
            throw new IllegalStateException("qdrant collection vector configuration is missing");
        }
        int dimension = vectors.path("size").asInt(-1);
        String distance = vectors.path("distance").asText("");
        if (dimension != properties.getEmbeddingDimension()) {
            throw new IllegalStateException("qdrant collection dimension mismatch");
        }
        if (!"Cosine".equalsIgnoreCase(distance)) {
            throw new IllegalStateException("qdrant collection distance mismatch");
        }
    }

    private List<List<Double>> embedRest(List<String> texts) {
        boolean ollama = "ollama".equalsIgnoreCase(properties.getEmbeddingProvider());
        String path = ollama ? "/api/embed" : "/v1/embeddings";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getEmbeddingModel());
        body.put("input", texts);
        if (ollama) body.put("truncate", false);
        else body.put("encoding_format", "float");
        var request = embeddingClient.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
        if (properties.getEmbeddingApiKey() != null && !properties.getEmbeddingApiKey().isBlank()) {
            request = request.header("Authorization", "Bearer " + properties.getEmbeddingApiKey());
        }
        JsonNode response = request.retrieve().body(JsonNode.class);
        JsonNode embeddings = response == null ? null : response.path(ollama ? "embeddings" : "data");
        if (embeddings == null || !embeddings.isArray() || embeddings.size() != texts.size()) {
            throw new IllegalStateException("embedding response count mismatch");
        }
        List<List<Double>> vectors = new ArrayList<>(Collections.nCopies(texts.size(), null));
        for (int position = 0; position < embeddings.size(); position++) {
            JsonNode item = embeddings.get(position);
            int index = position;
            if (!ollama) {
                if (!item.path("index").isIntegralNumber() || !item.path("index").canConvertToInt()) {
                    throw new IllegalStateException("embedding response index is missing");
                }
                index = item.path("index").asInt();
            }
            if (index < 0 || index >= texts.size() || vectors.get(index) != null) {
                throw new IllegalStateException("embedding response index is invalid");
            }
            JsonNode embedding = ollama ? item : item.path("embedding");
            if (!embedding.isArray() || embedding.size() != properties.getEmbeddingDimension()) {
                throw new IllegalStateException("embedding dimension mismatch");
            }
            List<Double> vector = new ArrayList<>(embedding.size());
            for (JsonNode value : embedding) {
                if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
                    throw new IllegalStateException("embedding contains a non-finite or non-numeric value");
                }
                vector.add(value.asDouble());
            }
            vectors.set(index, vector);
        }
        return vectors;
    }

    private List<Double> toVector(Embedding embedding) {
        if (embedding == null) {
            throw new IllegalStateException("embedding item is empty");
        }
        List<Double> vector = new ArrayList<>();
        for (double value : embedding.vectorAsDoubleArray()) {
            if (!Double.isFinite(value)) {
                throw new IllegalStateException("embedding contains a non-finite value");
            }
            vector.add(value);
        }
        if (vector.size() != properties.getEmbeddingDimension()) {
            throw new IllegalStateException("embedding dimension mismatch");
        }
        return vector;
    }

    private void requireOk(JsonNode response) {
        if (response == null || !"ok".equals(response.path("status").asText())) {
            throw new IllegalStateException("qdrant response did not confirm success");
        }
    }

    private void requireCompleted(JsonNode response) {
        requireOk(response);
        if (!"completed".equals(response.at("/result/status").asText())) {
            throw new IllegalStateException("qdrant write did not complete");
        }
    }

    private static RestClient client(String baseUrl, RagProperties properties, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }
}
