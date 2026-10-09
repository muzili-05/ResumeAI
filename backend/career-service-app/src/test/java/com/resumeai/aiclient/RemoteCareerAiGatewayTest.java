package com.resumeai.aiclient;

import com.resumeai.aicontract.AiModels;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.logging.RequestIdContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RemoteCareerAiGatewayTest {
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
    void doesNotRetryFailedInternalCall() {
        server.expect(once(), requestTo("http://career-ai/internal/v1/resume/parse"))
                .andRespond(withServiceUnavailable());

        assertThatThrownBy(() -> gateway.parse(new AiModels.ResumeParseRequest("resume")))
                .isInstanceOf(BusinessException.class);
        server.verify();
    }
}
