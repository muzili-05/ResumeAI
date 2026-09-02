package com.resumeai.agent.controller;

import com.resumeai.agent.dto.AgentExecutionTraceResponse;
import com.resumeai.agent.service.trace.AgentExecutionTraceService;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 当前用户拥有的 A3 计划、预算和安全工具调用轨迹。 */
@RestController
@RequestMapping("/api/agent-runs")
@RequiredArgsConstructor
@Validated
public class AgentExecutionTraceController {
    private final AgentExecutionTraceService service;

    @GetMapping("/{runId}/execution-trace")
    public ApiResponse<AgentExecutionTraceResponse> trace(
            @PathVariable @Positive Long runId,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.trace(runId, authentication.getName()));
    }
}
