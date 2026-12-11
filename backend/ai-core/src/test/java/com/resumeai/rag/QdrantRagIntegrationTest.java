package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.*;

/** 真实 Qdrant 契约测试；向量由固定本地适配器生成，不代表 bge-m3 语义质量评测。 */
@EnabledIfEnvironmentVariable(named = "RAG_QDRANT_TEST_URL", matches = "http://127\\.0\\.0\\.1:[0-9]+")
class QdrantRagIntegrationTest {
    private static final List<String> TERMS = List.of("spring", "mysql", "rabbitmq", "redis", "rag", "简历", "prometheus");
    @Test
    void corpusSearchIdempotencyVersionReplacementAndFailureRecovery() throws Exception {
        String url = System.getenv("RAG_QDRANT_TEST_URL");
        var properties = new RagProperties();
        properties.setEnabled(true);
        properties.setQdrantUrl(url);
        properties.setCollection("resumeai_rag_test_" + UUID.randomUUID().toString().replace("-", ""));
        properties.setEmbeddingDimension(8);
        properties.setIngestBatchSize(3);
        RestClient client = RestClient.builder().baseUrl(url).build();
        EmbeddingModel model = new EmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                // 入库文本是“章节\n\n正文”，检索查询拆段后不含换行，据此区分两者。
                return Response.from(segments.stream().map(segment -> segment.text().contains("\n")
                        ? vector(segment.text()) : queryVector(segment.text())).toList());
            }
        };
        var service = new QdrantRagService(properties, model, null, client, client);
        String collection = "/collections/" + properties.getCollection();
        try {
            List<RagDocument> corpus = RagKnowledgeIngestionRunner.loadDocuments(properties);
            assertThat(service.indexDocuments(corpus)).isEqualTo(corpus.size());
            assertThat(count(client, collection)).isEqualTo(corpus.size());
            assertThat(service.indexDocuments(corpus)).isEqualTo(corpus.size());
            assertThat(count(client, collection)).isEqualTo(corpus.size());

            for (var sample : Map.of("Spring 自调用事务", "java-spring.md",
                    "MySQL 联合索引", "mysql-transactions-indexes.md",
                    "RabbitMQ 消费确认", "redis-rabbitmq.md").entrySet()) {
                assertThat(service.search(sample.getKey(), 5)).extracting(RagSearchResult::source)
                        .as("fixed-adapter retrieval for %s", sample.getKey()).contains(sample.getValue());
            }
            assertThat(service.search("羽毛球扣杀动作", 3)).isEmpty();

            // 在同来源下插入无管理标记的点，证明清理不扩大到历史/外部数据。
            String unrelatedId = UUID.randomUUID().toString();
            client.put().uri(collection + "/points?wait=true").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("points", List.of(Map.of("id", unrelatedId,
                            "vector", List.of(1, 0, 0, 0, 0, 0, 0, 0),
                            "payload", Map.of("source", "java-spring.md", "content", "external legacy point")))))
                    .retrieve().toBodilessEntity();

            long oldJavaChunks = corpus.stream().filter(document -> document.source().equals("java-spring.md")).count();
            String oldVersion = corpus.stream().filter(document -> document.source().equals("java-spring.md"))
                    .findFirst().orElseThrow().documentVersion();
            properties.setIngestBatchSize(1);
            assertThatThrownBy(() -> service.indexDocuments(List.of(
                    new RagDocument("java-spring.md", "Spring 新版本第一片", "Spring", 0, "partial-v2"),
                    new RagDocument("java-spring.md", "SIMULATED_EMBED_FAILURE", "Spring", 1, "partial-v2"))))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(points(client, collection).stream()
                    .filter(point -> point.at("/payload/document_version").asText().equals(oldVersion)).count())
                    .isEqualTo(oldJavaChunks);

            var replacement = new RagDocument("java-spring.md", "Spring 新版本只保留一个有效章节", "Spring", 0, "complete-v3");
            assertThat(service.indexDocuments(List.of(replacement))).isEqualTo(1);
            var after = points(client, collection);
            assertThat(after).filteredOn(point -> point.at("/payload/source").asText().equals("java-spring.md"))
                    .hasSize(2);
            assertThat(after).anyMatch(point -> point.path("id").asText().equals(unrelatedId));
            assertThat(after).noneMatch(point -> point.at("/payload/document_version").asText().equals("partial-v2")
                    || point.at("/payload/document_version").asText().equals(oldVersion));
            assertThat(count(client, collection)).isEqualTo(corpus.size() - oldJavaChunks + 2);
        } finally {
            // 名称由本次测试生成且固定为 test 前缀；只删除该隔离 collection。
            client.delete().uri(collection).retrieve().toBodilessEntity();
            assertThatThrownBy(() -> client.get().uri(collection).retrieve().toBodilessEntity())
                    .isInstanceOf(HttpClientErrorException.NotFound.class);
        }
    }

    private long count(RestClient client, String collection) {
        JsonNode response = client.post().uri(collection + "/points/count").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("exact", true)).retrieve().body(JsonNode.class);
        return response.at("/result/count").asLong();
    }

    private List<JsonNode> points(RestClient client, String collection) {
        JsonNode response = client.post().uri(collection + "/points/scroll").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("limit", 256, "with_payload", true)).retrieve().body(JsonNode.class);
        return StreamSupport.stream(response.at("/result/points").spliterator(), false).toList();
    }

    /** 固定适配器的无词条查询使用反向向量，验证 Qdrant 阈值与空召回链路。 */
    private static Embedding queryVector(String query) {
        if (TERMS.stream().anyMatch(query.toLowerCase(Locale.ROOT)::contains)) return vector(query);
        float[] unmatched = new float[8];
        Arrays.fill(unmatched, -1);
        return Embedding.from(unmatched);
    }

    /** 按固定词条计数生成入库向量；不含任何词条的文本落在最后一维。 */
    private static Embedding vector(String text) {
        if (text.contains("SIMULATED_EMBED_FAILURE")) throw new IllegalStateException("isolated embedding failure");
        String normalized = text.toLowerCase(Locale.ROOT);
        float[] vector = new float[8];
        boolean found = false;
        for (int i = 0; i < TERMS.size(); i++) {
            String term = TERMS.get(i);
            for (int start = 0; (start = normalized.indexOf(term, start)) >= 0; start += term.length()) {
                vector[i]++;
                found = true;
            }
        }
        if (!found) vector[7] = 1;
        return Embedding.from(vector);
    }
}
