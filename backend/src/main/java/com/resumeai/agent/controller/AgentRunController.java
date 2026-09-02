package com.resumeai.agent.controller;

import com.resumeai.agent.dto.AgentArtifactResponse;
import com.resumeai.agent.dto.AgentRunDetailResponse;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 当前用户的 Agent Run 时间线、产物与取消接口。 */
@RestController
@RequestMapping("/api/agent-runs")
@RequiredArgsConstructor
@Validated
public class AgentRunController {
    private final AgentRunService service;

    @GetMapping("/{id}")
    public ApiResponse<AgentRunDetailResponse> detail(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.detail(id, authentication.getName()));
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<AgentRunDetailResponse> cancel(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.cancel(id, authentication.getName()));
    }

    @GetMapping("/{runId}/artifacts/{artifactId}")
    public ApiResponse<AgentArtifactResponse> artifact(
            @PathVariable @Positive Long runId,
            @PathVariable @Positive Long artifactId,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.artifact(
                runId,
                artifactId,
                authentication.getName()
        ));
    }
}
