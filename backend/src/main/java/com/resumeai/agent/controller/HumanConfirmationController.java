package com.resumeai.agent.controller;

import com.resumeai.agent.dto.HumanConfirmationAnswerRequest;
import com.resumeai.agent.dto.HumanConfirmationAnswerResponse;
import com.resumeai.agent.dto.HumanConfirmationListResponse;
import com.resumeai.agent.service.confirmation.HumanConfirmationService;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 当前用户逐项查看和回答 A4 无证据 Claim。 */
@RestController
@RequestMapping("/api/agent-runs")
@RequiredArgsConstructor
@Validated
public class HumanConfirmationController {
    private final HumanConfirmationService service;

    @GetMapping("/{runId}/confirmations")
    public ApiResponse<HumanConfirmationListResponse> list(
            @PathVariable @Positive Long runId,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.list(runId, authentication.getName()));
    }

    @PostMapping(
            "/{runId}/confirmations/{confirmationId}/answer"
    )
    public ApiResponse<HumanConfirmationAnswerResponse> answer(
            @PathVariable @Positive Long runId,
            @PathVariable @Positive Long confirmationId,
            @Valid @RequestBody HumanConfirmationAnswerRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.answer(
                runId,
                confirmationId,
                request,
                authentication.getName()
        ));
    }
}
