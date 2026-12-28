package com.resumeai.aiclient;

import com.resumeai.aicontract.AiModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.observability.ResumeAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RemoteCareerAiGatewayTest {
    private static final String PROFILE = """
            {"success":true,"code":"SUCCESS","message":"ok","data":{
              "professionalSummary":"s","skills":[],"experiences":[],"education":[],"highlights":[],"source":"LOCAL_DEMO"}}
            """;
    private MockRestServiceServer server;
    private RemoteCareerAiGateway gateway;

    @BeforeEach
    void setUp() {
        var properties = new AiRuntimeProperties();
        properties.setBaseUrl("http://career-ai");
        properties.setInternalToken("01234567890123456789012345678901");
        var builder = RestClient.builder().baseUrl(properties.getBaseUrl());
        server = MockRestServiceServer.bindTo(builder).build();
        gateway = new RemoteCareerAiGateway(properties, builder.build());
    }

    @Test
    void sendsInternalContractHeadersAndReadsEnvelope() throws Exception {
        var body = """
                {"success":true,"code":"SUCCESS","message":"ok","data":{
                  "professionalSummary":"Java developer","skills":["Java"],
                  "experiences":[],"education":[],"highlights":[],"source":"LOCAL_DEMO"}}
                """;
        server.expect(once(), requestTo("http://career-ai/internal/v1/resume/parse"))
                .andExpect(header("X-Internal-Service-Token", "01234567890123456789012345678901"))
                .andExpect(request -> assertThat(request.getHeaders().getFirst("X-Request-Id")).isNotBlank())
                .andExpect(request -> assertThat(Long.parseLong(
                        request.getHeaders().getFirst("X-Request-Deadline-Epoch-Ms")))
                        .isGreaterThan(System.currentTimeMillis()))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        var result = gateway.parse(new AiModels.ResumeParseRequest("Java developer resume"));

        assertThat(result.professionalSummary()).isEqualTo("Java developer");
        server.verify();
    }

    @Test
    void forwardsCurrentRequestIdToAiService() {
        var body = """
                {"success":true,"code":"SUCCESS","message":"ok","data":{
                  "professionalSummary":"s","skills":[],"experiences":[],"education":[],"highlights":[],"source":"LOCAL_DEMO"}}
                """;
        server.expect(once(), requestTo("http://career-ai/internal/v1/resume/parse"))
                .andExpect(header("X-Request-Id", "req-from-api"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        MDC.put(RequestIdContext.MDC_KEY, "req-from-api");
        try {
            gateway.parse(new AiModels.ResumeParseRequest("resume"));
        } finally {
            MDC.remove(RequestIdContext.MDC_KEY);
        }
        server.verify();
    }

    @Test
    void rejectsCallFastWhenConcurrentLimitIsReached() throws Exception {
        var properties = properties();
        properties.setMaxConcurrentCalls(1);
        properties.setAcquireTimeoutMs(0);
        var builder = RestClient.builder().baseUrl(properties.getBaseUrl());
        var slowServer = MockRestServiceServer.bindTo(builder).build();
        var registry = new SimpleMeterRegistry();
        var metrics = new ResumeAiMetrics(registry);
        var limited = new RemoteCareerAiGateway(properties, builder.build(), builder.build(), builder.build(), metrics);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        slowServer.expect(once(), requestTo("http://career-ai/internal/v1/resume/parse"))
                .andRespond(request -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return withSuccess(PROFILE, MediaType.APPLICATION_JSON).createResponse(request);
                });

        var first = CompletableFuture.runAsync(() -> limited.parse(new AiModels.ResumeParseRequest("resume")));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> limited.parse(new AiModels.ResumeParseRequest("resume")))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AI_SERVICE_BUSY));
        release.countDown();
        first.get(5, TimeUnit.SECONDS);

        slowServer.verify();
        assertThat(clientCalls(registry, "busy")).isEqualTo(1.0);
        assertThat(clientCalls(registry, "success")).isEqualTo(1.0);
    }

    @Test
    void recognizesReadTimeoutWrappedByRestClient() {
        var wrapped = new org.springframework.web.client.RestClientException("Error while extracting response",
                new java.io.UncheckedIOException(new java.net.SocketTimeoutException("Read timed out")));

        assertThat(RemoteCareerAiGateway.isTimeout(wrapped)).isTrue();
        assertThat(RemoteCareerAiGateway.isTimeout(new IllegalStateException("boom"))).isFalse();
    }

    @Test
    void knowledgeSearchUsesDedicatedShortTimeoutClient() {
        var properties = properties();
        var generationBuilder = RestClient.builder().baseUrl(properties.getBaseUrl());
        var searchBuilder = RestClient.builder().baseUrl(properties.getBaseUrl());
        var generationServer = MockRestServiceServer.bindTo(generationBuilder).build();
        var searchServer = MockRestServiceServer.bindTo(searchBuilder).build();
        var split = new RemoteCareerAiGateway(properties, generationBuilder.build(), searchBuilder.build(), searchBuilder.build(), null);
        searchServer.expect(once(), requestTo("http://career-ai/internal/v1/rag/search"))
                .andRespond(withSuccess("""
                        {"success":true,"code":"SUCCESS","message":"ok","data":[]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(split.search("Redis", 3, "alice")).isEmpty();

        searchServer.verify();
        generationServer.verify();
    }

    @Test
    void doesNotRetryFailedInternalCall() {
        server.expect(once(), requestTo("http://career-ai/internal/v1/resume/parse"))
                .andRespond(withServiceUnavailable());

        assertThatThrownBy(() -> gateway.parse(new AiModels.ResumeParseRequest("resume")))
                .isInstanceOf(BusinessException.class);
        server.verify();
    }

    private static AiRuntimeProperties properties() {
        var properties = new AiRuntimeProperties();
        properties.setBaseUrl("http://career-ai");
        properties.setInternalToken("01234567890123456789012345678901");
        return properties;
    }

    private static double clientCalls(SimpleMeterRegistry registry, String result) {
        var counter = registry.find("resumeai.ai.client.calls").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }
}
