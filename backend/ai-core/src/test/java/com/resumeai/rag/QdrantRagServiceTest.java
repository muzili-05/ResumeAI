package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class QdrantRagServiceTest {
    private static final String COLLECTION = "http://qdrant.test/collections/test_rag_contract";
    private static final String COLLECTION_RESPONSE = """
            {"status":"ok","result":{"config":{"params":{"vectors":{"size":2,"distance":"Cosine"}}}}}
            """;
    private static final String COMPLETED = "{\"status\":\"ok\",\"result\":{\"status\":\"completed\"}}";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private RagProperties properties;
    private MockRestServiceServer embeddingServer;
    private MockRestServiceServer qdrantServer;
    private RestClient embeddingClient;
    private RestClient qdrantClient;
    private QdrantRagService service;
    private final List<String> events = new ArrayList<>();
    private final List<JsonNode> writtenPoints = new ArrayList<>();

    @BeforeEach
    void setUp() {
        properties = new RagProperties();
        properties.setEnabled(true);
        properties.setCollection("test_rag_contract");
        properties.setEmbeddingDimension(2);
        properties.setIngestBatchSize(2);
        var embeddingBuilder = RestClient.builder().baseUrl("http://embedding.test");
        var qdrantBuilder = RestClient.builder().baseUrl("http://qdrant.test");
        embeddingServer = MockRestServiceServer.bindTo(embeddingBuilder).build();
        qdrantServer = MockRestServiceServer.bindTo(qdrantBuilder).build();
        embeddingClient = embeddingBuilder.build();
        qdrantClient = qdrantBuilder.build();
        service = new QdrantRagService(properties, null, null, embeddingClient, qdrantClient);
    }

    @AfterEach
    void verifyRequests() {
        embeddingServer.verify();
        qdrantServer.verify();
    }

    @Test
    void writesEachBatchBeforeEmbeddingNextBatchAndCleansOnlyCompletedSource() {
        expectCollection();
        expectOllama(List.of("Java\n\n第一片", "Java\n\n第二片"), "[[1,0],[0,1]]");
        expectWrite(2, COMPLETED);
        expectOllama(List.of("Spring\n\n第三片"), "[[0.5,0.5]]");
        expectWrite(1, COMPLETED);
        expectDelete("java.md", "v2", COMPLETED);

        int indexed = service.indexDocuments(List.of(
                document("java.md", "第一片", "Java", 0, "v2"),
                document("java.md", "第二片", "Java", 1, "v2"),
                document("java.md", "第三片", "Spring", 2, "v2")));

        assertThat(indexed).isEqualTo(3);
        assertThat(events).containsExactly("collection", "embed:2", "upsert:2", "embed:1", "upsert:1", "delete:java.md");
        assertThat(writtenPoints).allSatisfy(point -> {
            assertThat(point.at("/payload/managed_by").asText()).isEqualTo("resumeai-rag");
            assertThat(point.at("/payload/document_version").asText()).isEqualTo("v2");
        });
        assertThat(writtenPoints.get(0).at("/payload/content").asText()).isEqualTo("第一片");
        assertThat(writtenPoints.get(2).at("/payload/section").asText()).isEqualTo("Spring");
    }

    @Test
    void successfulSourceIsCleanedBeforeFailingAnotherSourceWithoutDeletingFailedSourcesOldVersion() {
        expectCollection();
        expectOllama(List.of("完整来源"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        expectDelete("a.md", "v2", COMPLETED);
        expectOllama(List.of("失败来源"), "[]");

        assertThatThrownBy(() -> service.indexDocuments(List.of(
                document("a.md", "完整来源", "", 0, "v2"),
                document("b.md", "失败来源", "", 0, "v2"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("count");
        assertThat(events).containsExactly("collection", "embed:1", "upsert:1", "delete:a.md", "embed:1");
    }

    @Test
    void retriesUseStablePointIdsAfterPartialWriteAndOnlyThenCleanOldVersion() {
        properties.setIngestBatchSize(1);
        List<RagDocument> documents = List.of(document("a.md", "甲", "", 0, "v2"), document("a.md", "乙", "", 1, "v2"));
        expectCollection();
        expectOllama(List.of("甲"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        expectOllama(List.of("乙"), "[]");
        expectCollection();
        expectOllama(List.of("甲"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        expectOllama(List.of("乙"), "[[0,1]]");
        expectWrite(1, COMPLETED);
        expectDelete("a.md", "v2", COMPLETED);

        assertThatThrownBy(() -> service.indexDocuments(documents)).isInstanceOf(IllegalStateException.class);
        assertThat(events).doesNotContain("delete:a.md");
        assertThat(service.indexDocuments(documents)).isEqualTo(2);
        assertThat(writtenPoints.get(0).path("id").asText()).isEqualTo(writtenPoints.get(1).path("id").asText());
        assertThat(writtenPoints.get(2).path("id").asText()).isNotEqualTo(writtenPoints.get(0).path("id").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"ok\",\"result\":{\"status\":\"acknowledged\"}}",
            "{\"status\":\"ok\",\"result\":{\"status\":\"wait_timeout\"}}",
            "{\"status\":{\"error\":\"write failed\"},\"result\":{\"status\":\"completed\"}}",
            "{}"
    })
    void unconfirmedUpsertNeverDeletesOldVersion(String response) {
        expectCollection();
        expectOllama(List.of("知识"), "[[1,0]]");
        expectWrite(1, response);

        assertThatThrownBy(() -> service.indexDocuments(List.of(document("a.md", "知识", "", 0, "v2"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(events).doesNotContain("delete:a.md");
    }

    @Test
    void failedCleanupIsReportedInsteadOfClaimingSuccessfulIngestion() {
        expectCollection();
        expectOllama(List.of("知识"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        expectDelete("a.md", "v2", "{\"status\":\"ok\",\"result\":{\"status\":\"acknowledged\"}}");

        assertThatThrownBy(() -> service.indexDocuments(List.of(document("a.md", "知识", "", 0, "v2"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not complete");
    }

    @Test
    void unversionedCompatibilityInputNeverTriggersCleanup() {
        expectCollection();
        expectOllama(List.of("知识"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        assertThat(service.indexDocuments(List.of(new RagDocument("legacy.md", "知识")))).isEqualTo(1);
        assertThat(events).containsExactly("collection", "embed:1", "upsert:1");
    }

    @ParameterizedTest
    @MethodSource("invalidSnapshots")
    void rejectsInvalidSnapshotBeforeAnyExternalRequest(List<RagDocument> documents) {
        assertThatThrownBy(() -> service.indexDocuments(documents)).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<List<RagDocument>> invalidSnapshots() {
        return Stream.of(
                List.of(document("a", "甲", "", 0, "v1"), document("a", "乙", "", 1, "v2")),
                List.of(document("a", "甲", "", 0, "v1"), document("a", "乙", "", 0, "v1")),
                List.of(document("a", "甲", "", 1, "v1")),
                List.of(document("a", "甲", "", 0, "v1"), document("a", "乙", "", 2, "v1")),
                List.of(document("a", " ", "", 0, "v1")),
                List.of(document(" ", "甲", "", 0, "v1")),
                List.of(document("a", "甲", "", -1, "")));
    }

    @Test
    void createsOnlyMissingCollectionAndReadsItsConfigurationBack() {
        qdrantServer.expect(requestTo(COLLECTION)).andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        qdrantServer.expect(requestTo(COLLECTION)).andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"vectors\":{\"size\":2,\"distance\":\"Cosine\"}}"))
                .andRespond(withSuccess("{\"status\":\"ok\",\"result\":true}", MediaType.APPLICATION_JSON));
        expectCollection();
        expectOllama(List.of("知识"), "[[1,0]]");
        expectWrite(1, COMPLETED);
        assertThat(service.indexDocuments(List.of(new RagDocument("a.md", "知识")))).isEqualTo(1);
    }

    @Test
    void collectionOutageDoesNotTriggerCollectionCreation() {
        qdrantServer.expect(requestTo(COLLECTION)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> service.indexDocuments(List.of(new RagDocument("a.md", "知识"))))
                .isInstanceOf(org.springframework.web.client.HttpServerErrorException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"ok\",\"result\":{}}",
            "{\"status\":\"error\",\"result\":{}}",
            "{\"status\":\"ok\",\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":3,\"distance\":\"Cosine\"}}}}}",
            "{\"status\":\"ok\",\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":2,\"distance\":\"Dot\"}}}}}",
            "{\"status\":\"ok\",\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":2}}}}}"
    })
    void rejectsInvalidOrIncompatibleCollectionBeforeEmbedding(String response) {
        qdrantServer.expect(requestTo(COLLECTION)).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.indexDocuments(List.of(new RagDocument("a.md", "知识"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[[1,0],[0,1]]", "[[1]]", "[[null,1]]", "[[\"0.3\",1]]", "[[1e309,1]]"})
    void rejectsMalformedRestEmbeddingBeforeWriting(String vectors) {
        expectCollection();
        expectOllama(List.of("知识"), vectors);
        assertThatThrownBy(() -> service.indexDocuments(List.of(new RagDocument("a.md", "知识"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void openAiCompatibleEmbeddingsAreReorderedByTheirResponseIndex() {
        properties.setEmbeddingProvider("openai-compatible");
        properties.setEmbeddingApiKey("isolated-test-key");
        expectCollection();
        embeddingServer.expect(requestTo("http://embedding.test/v1/embeddings"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer isolated-test-key"))
                .andExpect(jsonPath("$.input[0]").value("标题\n\n甲"))
                .andExpect(jsonPath("$.encoding_format").value("float"))
                .andRespond(withSuccess("{\"data\":[{\"index\":1,\"embedding\":[0,1]},{\"index\":0,\"embedding\":[1,0]}]}", MediaType.APPLICATION_JSON));
        expectWrite(2, COMPLETED);

        assertThat(service.indexDocuments(List.of(document("a.md", "甲", "标题", 0, ""), new RagDocument("a.md", "乙"))))
                .isEqualTo(2);
        assertThat(writtenPoints.get(0).path("vector").toString()).isEqualTo("[1.0,0.0]");
        assertThat(writtenPoints.get(1).path("vector").toString()).isEqualTo("[0.0,1.0]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[{\"embedding\":[1,0]}]", "[{\"index\":-1,\"embedding\":[1,0]}]", "[{\"index\":1,\"embedding\":[1,0]}]"})
    void rejectsMissingOrInvalidOpenAiEmbeddingIndex(String data) {
        properties.setEmbeddingProvider("openai-compatible");
        expectCollection();
        embeddingServer.expect(requestTo("http://embedding.test/v1/embeddings"))
                .andRespond(withSuccess("{\"data\":" + data + "}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.indexDocuments(List.of(new RagDocument("a.md", "知识"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void langChainBatchReceivesSectionAndValidatesVectorCount() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embedAll(anyList())).thenAnswer(invocation -> {
            List<dev.langchain4j.data.segment.TextSegment> segments = invocation.getArgument(0);
            assertThat(segments.get(0).text()).isEqualTo("Java\n\n知识");
            return Response.from(List.<Embedding>of());
        });
        service = new QdrantRagService(properties, model, null, embeddingClient, qdrantClient);
        expectCollection();
        assertThatThrownBy(() -> service.indexDocuments(List.of(document("a.md", "知识", "Java", 0, "v1"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("incomplete");
    }

    @ParameterizedTest
    @MethodSource("invalidLangChainVectors")
    void rejectsInvalidLangChainVectorsBeforeWriting(float[] vector) {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embedAll(anyList())).thenReturn(Response.from(List.of(Embedding.from(vector))));
        service = new QdrantRagService(properties, model, null, embeddingClient, qdrantClient);
        expectCollection();
        assertThatThrownBy(() -> service.indexDocuments(List.of(new RagDocument("a.md", "知识"))))
                .isInstanceOf(IllegalStateException.class);
    }

    static Stream<float[]> invalidLangChainVectors() {
        return Stream.of(new float[]{1}, new float[]{Float.NaN, 1}, new float[]{Float.POSITIVE_INFINITY, 1});
    }

    @Test
    void searchTrimsBoundsThresholdsDeduplicatesAndRetainsSection() {
        properties.setQueryMaxLength(4);
        properties.setMaxSearchK(6);
        properties.setMinScore(0.4);
        expectOllama(List.of("Java"), "[[1,0]]");
        qdrantServer.expect(requestTo(COLLECTION + "/points/search/batch"))
                .andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.searches.length()").value(1))
                .andExpect(jsonPath("$.searches[0].limit").value(6))
                .andExpect(jsonPath("$.searches[0].score_threshold").value(0.4))
                .andExpect(jsonPath("$.searches[0].with_payload").value(true))
                .andRespond(withSuccess("""
                        {"status":"ok","result":[[
                          {"id":"first","score":0.9,"payload":{"source":"java.md","content":"事务","section":"Spring"}},
                          {"id":"duplicate","score":0.8,"payload":{"source":"java.md","content":"事务"}},
                          {"id":"below","score":0.3,"payload":{"source":"other.md","content":"无关"}},
                          {"id":"empty","score":0.7,"payload":{"content":" "}},
                          {"id":"invalid-score","score":"high","payload":{"content":"伪造"}},
                          {"id":"second","score":0.4,"payload":{"source":"other.md","content":"事务"}}
                        ]]}
                        """, MediaType.APPLICATION_JSON));

        var results = service.search("  Java 服务开发  ", 3);
        assertThat(results).extracting(RagSearchResult::id).containsExactly("first", "second");
        assertThat(results.get(0).section()).isEqualTo("Spring");
    }

    @Test
    void multiLineQueryEmbedsSegmentsInOneBatchAndMergesResultsRoundRobin() {
        expectOllama(List.of("1. 熟悉 Spring 事务机制", "2. 熟悉 Redis 分布式锁"), "[[1,0],[0,1]]");
        qdrantServer.expect(requestTo(COLLECTION + "/points/search/batch"))
                .andExpect(jsonPath("$.searches.length()").value(2))
                .andExpect(jsonPath("$.searches[1].vector[1]").value(1.0))
                .andRespond(withSuccess("""
                        {"status":"ok","result":[
                          [{"id":"tx-1","score":0.7,"payload":{"source":"spring.md","content":"事务一"}},
                           {"id":"tx-2","score":0.6,"payload":{"source":"spring.md","content":"事务二"}}],
                          [{"id":"lock-1","score":0.9,"payload":{"source":"redis.md","content":"锁一"}},
                           {"id":"lock-2","score":0.8,"payload":{"source":"redis.md","content":"锁二"}}]
                        ]}
                        """, MediaType.APPLICATION_JSON));

        // 任职要求标题行和过短的行不参与检索；每段先各取第一名，第二轮再补。
        assertThat(service.search("任职要求：\n1. 熟悉 Spring 事务机制\n2. 熟悉 Redis 分布式锁\n加分", 3))
                .extracting(RagSearchResult::id).containsExactly("tx-1", "lock-1", "tx-2");
    }

    @Test
    void nonPositiveTopKClampsToOneAndStopsAfterFirstAcceptedResult() {
        expectOllama(List.of("Java"), "[[1,0]]");
        qdrantServer.expect(requestTo(COLLECTION + "/points/search/batch"))
                .andExpect(jsonPath("$.searches[0].limit").value(2))
                .andRespond(withSuccess("""
                        {"status":"ok","result":[[
                        {"id":"1","score":0.9,"payload":{"content":"第一条"}},
                        {"id":"2","score":0.8,"payload":{"content":"第二条"}}]]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(service.search("Java", 0)).extracting(RagSearchResult::id).containsExactly("1");
    }

    @Test
    void disabledAndEmptyCallsNeverContactDependencies() {
        assertThat(service.search(null, null)).isEmpty();
        assertThat(service.search("  ", 3)).isEmpty();
        assertThat(service.indexDocuments(null)).isZero();
        assertThat(service.indexDocuments(List.of())).isZero();
        assertThat(service.indexDocuments(List.of(new RagDocument("a", " ")))).isZero();
        properties.setEnabled(false);
        assertThat(service.search("Java", 3)).isEmpty();
        assertThat(service.indexDocuments(List.of(new RagDocument("a", "知识")))).isZero();
    }

    @Test
    void unavailableEmbeddingFallsBackToEmptySearchResults() {
        embeddingServer.expect(requestTo("http://embedding.test/api/embed"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(service.search("Java", null)).isEmpty();
    }

    @Test
    void unavailableQdrantFallsBackToEmptySearchResults() {
        expectOllama(List.of("Java"), "[[1,0]]");
        qdrantServer.expect(requestTo(COLLECTION + "/points/search/batch"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(service.search("Java", null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":\"error\",\"result\":[]}", "{\"status\":\"ok\",\"result\":{}}",
            "{\"status\":\"ok\",\"result\":[]}", "{\"status\":\"ok\",\"result\":[{}]}"})
    void malformedQdrantSearchResponseDegradesToEmpty(String response) {
        expectOllama(List.of("Java"), "[[1,0]]");
        qdrantServer.expect(requestTo(COLLECTION + "/points/search/batch"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertThat(service.search("Java", null)).isEmpty();
    }

    @Test
    void restEmbeddingUsesItsOwnTimeoutInsteadOfQdrantReadTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicBoolean embedded = new AtomicBoolean();
        server.createContext("/api/embed", exchange -> {
            exchange.getRequestBody().readAllBytes();
            try {
                Thread.sleep(700);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"embeddings\":[[1,0]]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            embedded.set(true);
        });
        server.createContext("/collections/test_rag_contract/points/search", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"status\":\"ok\",\"result\":[[{\"id\":\"1\",\"score\":0.8,\"payload\":{\"content\":\"知识\"}}]]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            properties.setEmbeddingBaseUrl(baseUrl);
            properties.setQdrantUrl(baseUrl);
            properties.setReadTimeoutMs(300);
            properties.setEmbeddingTimeoutMs(3000);
            var realClientService = new QdrantRagService(properties);
            assertThat(realClientService.search("Java", 1)).hasSize(1);
            assertThat(embedded).isTrue();
        } finally {
            server.stop(0);
        }
    }

    private void expectCollection() {
        qdrantServer.expect(requestTo(COLLECTION)).andExpect(method(HttpMethod.GET))
                .andExpect(request -> events.add("collection"))
                .andRespond(withSuccess(COLLECTION_RESPONSE, MediaType.APPLICATION_JSON));
    }

    private void expectOllama(List<String> inputs, String vectors) {
        embeddingServer.expect(requestTo("http://embedding.test/api/embed"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    JsonNode body = MAPPER.readTree(((MockClientHttpRequest) request).getBodyAsString());
                    assertThat(body.path("input")).isEqualTo(MAPPER.valueToTree(inputs));
                    assertThat(body.path("truncate").asBoolean()).isFalse();
                    events.add("embed:" + inputs.size());
                })
                .andRespond(withSuccess("{\"embeddings\":" + vectors + "}", MediaType.APPLICATION_JSON));
    }

    private void expectWrite(int size, String response) {
        qdrantServer.expect(requestTo(COLLECTION + "/points?wait=true")).andExpect(method(HttpMethod.PUT))
                .andExpect(request -> {
                    JsonNode points = MAPPER.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("points");
                    assertThat(points.size()).isEqualTo(size);
                    points.forEach(writtenPoints::add);
                    events.add("upsert:" + size);
                }).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    private void expectDelete(String source, String version, String response) {
        qdrantServer.expect(requestTo(COLLECTION + "/points/delete?wait=true")).andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    JsonNode filter = MAPPER.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("filter");
                    assertThat(filter.size()).isEqualTo(2);
                    assertThat(filter.path("must").size()).isEqualTo(2);
                    assertThat(filter.at("/must/0/key").asText()).isEqualTo("managed_by");
                    assertThat(filter.at("/must/0/match/value").asText()).isEqualTo("resumeai-rag");
                    assertThat(filter.at("/must/1/key").asText()).isEqualTo("source");
                    assertThat(filter.at("/must/1/match/value").asText()).isEqualTo(source);
                    assertThat(filter.path("must_not").size()).isEqualTo(1);
                    assertThat(filter.at("/must_not/0/key").asText()).isEqualTo("document_version");
                    assertThat(filter.at("/must_not/0/match/value").asText()).isEqualTo(version);
                    events.add("delete:" + source);
                }).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    private static RagDocument document(String source, String content, String section, int index, String version) {
        return new RagDocument(source, content, section, index, version);
    }
}
