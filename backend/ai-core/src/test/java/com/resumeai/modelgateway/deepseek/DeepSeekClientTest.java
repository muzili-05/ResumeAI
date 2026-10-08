package com.resumeai.modelgateway.deepseek;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class DeepSeekClientTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldParseContentAndProviderUsageFromHttpResponse() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<JsonNode> requestBody = new AtomicReference<>();
        String baseUrl = startServer(
                """
                        {
                          "choices": [
                            {
                              "message": {
                                "content": "{\\"source\\":\\"DEEPSEEK\\",\\"skills\\":[\\"Java\\"]}"
                              }
                            }
                          ],
                          "usage": {
                            "prompt_tokens": 12,
                            "completion_tokens": 8,
                            "total_tokens": 20
                          }
                        }
                        """,
                authorization,
                requestBody
        );
        DeepSeekClient client = new DeepSeekClient(baseUrl, "test-api-key", "deepseek-test", 3);

        Optional<DeepSeekChatResult> result = client.chatJsonWithUsage("system", "user");

        assertThat(result).hasValueSatisfying(value -> {
            assertThat(value.content()).contains("\"source\":\"DEEPSEEK\"");
            assertThat(value.usage()).isNotNull();
            assertThat(value.usage().promptTokens()).isEqualTo(12);
            assertThat(value.usage().completionTokens()).isEqualTo(8);
            assertThat(value.usage().totalTokens()).isEqualTo(20);
        });
        assertThat(authorization.get()).isEqualTo("Bearer test-api-key");
        assertThat(requestBody.get().path("model").asText()).isEqualTo("deepseek-test");
        assertThat(requestBody.get().path("response_format").path("type").asText()).isEqualTo("json_object");
    }

    @Test
    void shouldIgnoreInvalidProviderUsageWithoutDroppingContent() throws Exception {
        String baseUrl = startServer(
                """
                        {
                          "choices": [
                            {
                              "message": {
                                "content": "{\\"source\\":\\"DEEPSEEK\\"}"
                              }
                            }
                          ],
                          "usage": {
                            "prompt_tokens": 12,
                            "completion_tokens": 8,
                            "total_tokens": 10
                          }
                        }
                        """,
                new AtomicReference<>(),
                new AtomicReference<>()
        );
        DeepSeekClient client = new DeepSeekClient(baseUrl, "test-api-key", "deepseek-test", 3);

        Optional<DeepSeekChatResult> result = client.chatJsonWithUsage("system", "user");

        assertThat(result).hasValueSatisfying(value -> {
            assertThat(value.content()).contains("DEEPSEEK");
            assertThat(value.usage()).isNull();
        });
    }

    @Test
    void blankApiKeyShouldFailClosedWithoutCallingRemoteEndpoint() throws Exception {
        AtomicReference<JsonNode> requestBody = new AtomicReference<>();
        String baseUrl = startServer("{}", new AtomicReference<>(), requestBody);
        DeepSeekClient client = new DeepSeekClient(baseUrl, "", "deepseek-test", 3);

        Optional<DeepSeekChatResult> result = client.chatJsonWithUsage("system", "user");

        assertThat(result).isEmpty();
        assertThat(requestBody).hasValue(null);
    }

    private String startServer(
            String responseBody,
            AtomicReference<String> authorization,
            AtomicReference<JsonNode> requestBody
    ) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> handle(exchange, responseBody, authorization, requestBody));
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void handle(
            HttpExchange exchange,
            String responseBody,
            AtomicReference<String> authorization,
            AtomicReference<JsonNode> requestBody
    ) throws IOException {
        authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requestBody.set(OBJECT_MAPPER.readTree(body));
        byte[] response = responseBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}
