package com.resumeai.agent.controller;

import com.resumeai.agent.dto.AgentExecutionTraceResponse;
import com.resumeai.agent.service.trace.AgentExecutionTraceService;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AgentExecutionTraceControllerTest {
    private AgentExecutionTraceService service;
    private MockMvc mockMvc;
    private Authentication authentication;

    @BeforeEach
    void setUp() {
        service = mock(AgentExecutionTraceService.class);
        MethodValidationPostProcessor validation =
                new MethodValidationPostProcessor();
        validation.afterPropertiesSet();
        AgentExecutionTraceController controller =
                (AgentExecutionTraceController)
                        validation.postProcessAfterInitialization(
                                new AgentExecutionTraceController(service),
                                "agentExecutionTraceController"
                        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authentication = UsernamePasswordAuthenticationToken.authenticated(
                "alice",
                null,
                List.of()
        );
    }

    @Test
    void shouldReturnTheFrozenTraceShapeWithoutInternalExecutionData()
            throws Exception {
        when(service.trace(301L, "alice")).thenReturn(trace());

        mockMvc.perform(get("/api/agent-runs/301/execution-trace")
                        .principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value(301))
                .andExpect(jsonPath("$.data.workflowVersion")
                        .value("career-planner-v3"))
                .andExpect(jsonPath("$.data.traceRevision").value(4))
                .andExpect(jsonPath("$.data.plan.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.plan.nodes[0].nodeId")
                        .value("node-gap"))
                .andExpect(jsonPath("$.data.plan.nodes[0].dependsOn[0]")
                        .value("node-evidence"))
                .andExpect(jsonPath("$.data.budget.usedToolCalls").value(1))
                .andExpect(jsonPath("$.data.calls[0].inputArtifactIds[0]")
                        .value(501))
                .andExpect(jsonPath("$.data.calls[0].resultArtifactId")
                        .value(503))
                .andExpect(jsonPath("$.data.calls[0].executionToken")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.calls[0].requestSummaryJson")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.calls[0].requestJson")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.calls[0].responseJson")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.calls[0].errorMessage")
                        .doesNotExist());

        verify(service).trace(301L, "alice");
    }

    @Test
    void shouldPreserveTheSame404ForAnUnownedRun() throws Exception {
        when(service.trace(301L, "bob")).thenThrow(
                new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Agent Run 不存在"
                )
        );
        Authentication bob = UsernamePasswordAuthenticationToken.authenticated(
                "bob",
                null,
                List.of()
        );

        mockMvc.perform(get("/api/agent-runs/301/execution-trace")
                        .principal(bob))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code")
                        .value(ErrorCode.RESOURCE_NOT_FOUND.name()));

        verify(service).trace(301L, "bob");
    }

    @Test
    void shouldRejectNonPositiveRunIdBeforeCallingTheService()
            throws Exception {
        mockMvc.perform(get("/api/agent-runs/0/execution-trace")
                        .principal(authentication))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code")
                        .value(ErrorCode.VALIDATION_FAILED.name()));

        verifyNoInteractions(service);
    }

    private AgentExecutionTraceResponse trace() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 29, 10, 0);
        var node = new AgentExecutionTraceResponse.PlanNodeTrace(
                "node-gap",
                404L,
                4,
                "ANALYZE_GAP",
                "GAP_ANALYSIS",
                "gap-analyzer",
                "1.0.0",
                "career-agent.gap-analysis-input",
                "career-agent.gap-report",
                "1.0.0",
                List.of("node-evidence"),
                5_000,
                2,
                0,
                "RETRY_THEN_FAIL"
        );
        var call = new AgentExecutionTraceResponse.ToolCallTrace(
                801L,
                404L,
                4,
                "ANALYZE_GAP",
                "node-gap",
                1,
                1,
                "gap-analyzer",
                "1.0.0",
                "career-agent.gap-analysis-input",
                "career-agent.gap-report",
                "1.0.0",
                "SUCCEEDED",
                "a".repeat(64),
                "b".repeat(64),
                List.of(501L, 502L),
                503L,
                0,
                "LOCAL",
                12L,
                null,
                false,
                now,
                now.plusSeconds(5),
                now.plusNanos(12_000_000)
        );
        return new AgentExecutionTraceResponse(
                301L,
                "career-planner-v3",
                4L,
                new AgentExecutionTraceResponse.PlanTrace(
                        901L,
                        "c".repeat(64),
                        "planner-v1",
                        "policy-v1",
                        "ACCEPTED",
                        null,
                        List.of(node)
                ),
                new AgentExecutionTraceResponse.BudgetTrace(
                        10,
                        12,
                        1,
                        3,
                        0,
                        600_000,
                        45_000,
                        2,
                        now.plusMinutes(10)
                ),
                List.of(call)
        );
    }
}
