package com.resumeai.agent.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.dto.AgentArtifactResponse;
import com.resumeai.agent.dto.AgentRunDetailResponse;
import com.resumeai.agent.dto.AgentStepResponse;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.service.run.AgentRunService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Agent Run HTTP 接口的身份透传、时间线和 404 隔离测试。 */
class AgentRunControllerTest {
    private AgentRunService service;
    private MockMvc mockMvc;
    private Authentication authentication;

    @BeforeEach
    void setUp() {
        service = mock(AgentRunService.class);
        MethodValidationPostProcessor validation = new MethodValidationPostProcessor();
        validation.afterPropertiesSet();
        AgentRunController validatedController = (AgentRunController)
                validation.postProcessAfterInitialization(
                        new AgentRunController(service),
                        "agentRunController"
                );
        mockMvc = MockMvcBuilders.standaloneSetup(validatedController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authentication = UsernamePasswordAuthenticationToken.authenticated(
                "alice",
                null,
                List.of()
        );
    }

    @Test
    void shouldReturnOwnedRunWithItsStepTimeline() throws Exception {
        when(service.detail(301L, "alice")).thenReturn(detail(AgentRunStatus.RUNNING));

        mockMvc.perform(get("/api/agent-runs/301").principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(301))
                .andExpect(jsonPath("$.data.aiJobId").value(88))
                .andExpect(jsonPath("$.data.checkpointStepNo").value(1))
                .andExpect(jsonPath("$.data.totalSteps").value(7))
                .andExpect(jsonPath("$.data.steps[0].stepNo").value(1))
                .andExpect(jsonPath("$.data.steps[0].stepType")
                        .value(AgentStepType.VALIDATE_GOAL.name()))
                .andExpect(jsonPath("$.data.steps[0].status")
                        .value(AgentStepStatus.SUCCEEDED.name()))
                .andExpect(jsonPath("$.data.steps[0].outputArtifactId").value(501))
                .andExpect(jsonPath("$.data.steps[0].attemptCount").value(1));

        verify(service).detail(301L, "alice");
    }

    @Test
    void shouldCancelOnlyTheAuthenticatedUsersRun() throws Exception {
        when(service.cancel(301L, "alice")).thenReturn(detail(AgentRunStatus.CANCELLED));

        mockMvc.perform(post("/api/agent-runs/301/cancel").principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(301))
                .andExpect(jsonPath("$.data.status")
                        .value(AgentRunStatus.CANCELLED.name()));

        verify(service).cancel(301L, "alice");
    }

    @Test
    void shouldReturnVerifiedOwnedArtifact() throws Exception {
        var content = new ObjectMapper().createObjectNode()
                .put("valid", true)
                .put("scope", "structure-only");
        when(service.artifact(301L, 501L, "alice")).thenReturn(
                new AgentArtifactResponse(
                        501L,
                        301L,
                        401L,
                        AgentArtifactType.FACT_CHECK_REPORT.name(),
                        1,
                        content,
                        "a".repeat(64),
                        LocalDateTime.of(2026, 7, 28, 10, 0)
                )
        );

        mockMvc.perform(get("/api/agent-runs/301/artifacts/501")
                        .principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(501))
                .andExpect(jsonPath("$.data.producerStepId").value(401))
                .andExpect(jsonPath("$.data.content.valid").value(true))
                .andExpect(jsonPath("$.data.content.scope").value("structure-only"));

        verify(service).artifact(301L, 501L, "alice");
    }

    @Test
    void shouldUseTheSameNotFoundResponseForMissingAndUnownedRuns() throws Exception {
        when(service.detail(301L, "bob")).thenThrow(
                new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Agent Run 不存在")
        );
        Authentication bob = UsernamePasswordAuthenticationToken.authenticated(
                "bob",
                null,
                List.of()
        );

        mockMvc.perform(get("/api/agent-runs/301").principal(bob))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(ErrorCode.RESOURCE_NOT_FOUND.name()))
                .andExpect(jsonPath("$.message").value("Agent Run 不存在"));

        verify(service).detail(301L, "bob");
    }

    @Test
    void shouldRejectNonPositiveRunIdBeforeCallingTheService() throws Exception {
        mockMvc.perform(get("/api/agent-runs/0").principal(authentication))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectNonPositiveArtifactIdBeforeCallingTheService() throws Exception {
        mockMvc.perform(get("/api/agent-runs/301/artifacts/0")
                        .principal(authentication))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

        verifyNoInteractions(service);
    }

    private AgentRunDetailResponse detail(AgentRunStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 10, 0);
        AgentStepResponse step = new AgentStepResponse(
                401L,
                1,
                AgentStepType.VALIDATE_GOAL.name(),
                AgentStepStatus.SUCCEEDED.name(),
                "校验目标岗位",
                "目标有效",
                501L,
                1,
                25L,
                null,
                null,
                now,
                now
        );
        return new AgentRunDetailResponse(
                301L,
                88L,
                7L,
                status.name(),
                1,
                7,
                null,
                null,
                List.of(step)
        );
    }
}
