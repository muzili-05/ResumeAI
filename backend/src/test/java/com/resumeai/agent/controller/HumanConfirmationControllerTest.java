package com.resumeai.agent.controller;

import com.resumeai.agent.dto.HumanConfirmationAnswerRequest;
import com.resumeai.agent.dto.HumanConfirmationAnswerResponse;
import com.resumeai.agent.dto.HumanConfirmationListResponse;
import com.resumeai.agent.dto.HumanConfirmationResponse;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.agent.service.confirmation.HumanConfirmationService;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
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

class HumanConfirmationControllerTest {
    private HumanConfirmationService service;
    private MockMvc mockMvc;
    private Authentication authentication;

    @BeforeEach
    void setUp() {
        service = mock(HumanConfirmationService.class);
        MethodValidationPostProcessor validation =
                new MethodValidationPostProcessor();
        validation.afterPropertiesSet();
        HumanConfirmationController controller =
                (HumanConfirmationController)
                        validation.postProcessAfterInitialization(
                                new HumanConfirmationController(service),
                                "humanConfirmationController"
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
    void shouldListOwnedClaimsWithoutAcceptingClaimContentFromBrowser()
            throws Exception {
        when(service.list(11L, "alice")).thenReturn(
                new HumanConfirmationListResponse(
                        11L,
                        AgentRunStatus.WAITING_HUMAN.name(),
                        List.of(response(
                                HumanConfirmationStatus.PENDING,
                                1,
                                null
                        ))
                )
        );

        mockMvc.perform(get("/api/agent-runs/11/confirmations")
                        .principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runStatus")
                        .value(AgentRunStatus.WAITING_HUMAN.name()))
                .andExpect(jsonPath("$.data.confirmations[0].claimText")
                        .value("使用 Kafka 构建消息链路"))
                .andExpect(jsonPath("$.data.confirmations[0].options[0]")
                        .value("CONFIRM"))
                .andExpect(jsonPath("$.data.confirmations[0].version")
                        .value(1));
        verify(service).list(11L, "alice");
    }

    @Test
    void shouldSubmitOnlyVersionAndDecisionForAuthenticatedUser()
            throws Exception {
        HumanConfirmationAnswerRequest request =
                new HumanConfirmationAnswerRequest(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.REMOVE
                );
        when(service.answer(11L, 41L, request, "alice")).thenReturn(
                new HumanConfirmationAnswerResponse(
                        response(
                                HumanConfirmationStatus.ANSWERED,
                                2,
                                EvidenceFactCheckModels
                                        .ConfirmationDecision.REMOVE
                        ),
                        AgentRunStatus.RUNNING.name(),
                        true
                )
        );

        mockMvc.perform(post(
                        "/api/agent-runs/11/confirmations/41/answer"
                )
                        .principal(authentication)
                        .contentType("application/json")
                        .content("""
                                {
                                  "confirmationVersion": 1,
                                  "decision": "REMOVE"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.confirmation.status")
                        .value("ANSWERED"))
                .andExpect(jsonPath("$.data.confirmation.version").value(2))
                .andExpect(jsonPath("$.data.confirmation.decision")
                        .value("REMOVE"))
                .andExpect(jsonPath("$.data.runStatus").value("RUNNING"))
                .andExpect(jsonPath("$.data.runResumed").value(true));
        verify(service).answer(11L, 41L, request, "alice");
    }

    @Test
    void shouldRejectMissingDecisionBeforeCallingService() throws Exception {
        mockMvc.perform(post(
                        "/api/agent-runs/11/confirmations/41/answer"
                )
                        .principal(authentication)
                        .contentType("application/json")
                        .content("""
                                {"confirmationVersion": 1}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code")
                        .value(ErrorCode.VALIDATION_FAILED.name()));
        verifyNoInteractions(service);
    }

    @Test
    void unownedConfirmationMustUseNotFoundResponse() throws Exception {
        HumanConfirmationAnswerRequest request =
                new HumanConfirmationAnswerRequest(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
                );
        when(service.answer(11L, 99L, request, "alice")).thenThrow(
                new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "人工确认项不存在"
                )
        );

        mockMvc.perform(post(
                        "/api/agent-runs/11/confirmations/99/answer"
                )
                        .principal(authentication)
                        .contentType("application/json")
                        .content("""
                                {
                                  "confirmationVersion": 1,
                                  "decision": "CONFIRM"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code")
                        .value(ErrorCode.RESOURCE_NOT_FOUND.name()))
                .andExpect(jsonPath("$.message")
                        .value("人工确认项不存在"));
    }

    private HumanConfirmationResponse response(
            HumanConfirmationStatus status,
            int version,
            EvidenceFactCheckModels.ConfirmationDecision decision
    ) {
        LocalDateTime now = LocalDateTime.of(2026, 7, 30, 10, 0);
        return new HumanConfirmationResponse(
                41L,
                11L,
                17L,
                31L,
                "claim_" + "a".repeat(64),
                EvidenceFactCheckModels.ClaimType.SUMMARY.name(),
                0,
                "使用 Kafka 构建消息链路",
                "b".repeat(64),
                "NO_SINGLE_EVIDENCE_COVERS_CLAIM",
                "是否确认？",
                List.of(
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                        EvidenceFactCheckModels.ConfirmationDecision.REMOVE
                ),
                status.name(),
                version,
                decision,
                status == HumanConfirmationStatus.ANSWERED ? now : null,
                now.minusMinutes(2),
                now
        );
    }
}
