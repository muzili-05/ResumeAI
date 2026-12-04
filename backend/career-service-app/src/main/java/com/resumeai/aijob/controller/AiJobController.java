package com.resumeai.aijob.controller;

import com.resumeai.aijob.dto.AiJobResponse;
import com.resumeai.aijob.dto.AiJobSummaryResponse;
import com.resumeai.aijob.service.AiJobService;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.resume.dto.AnalyzeResumeRequest;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 后台任务创建、查询和重试接口。
 */
@RestController
@RequestMapping("/api/ai-jobs")
@RequiredArgsConstructor
@Validated
public class AiJobController {
    private final AiJobService service;

    @PostMapping("/resume-optimization/{resumeId}")
    public ApiResponse<AiJobResponse> createResumeOptimization(
            @PathVariable @Positive Long resumeId,
            @Valid @RequestBody AnalyzeResumeRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.createResumeOptimization(
                resumeId,
                request.jobDescription(),
                authentication.getName()
        ));
    }

    /** 列出某份简历最近的分析记录。 */
    @GetMapping
    public ApiResponse<List<AiJobSummaryResponse>> listByResume(
            @RequestParam @Positive Long resumeId,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.listByResume(resumeId, authentication.getName()));
    }

    @GetMapping("/{id}")
    public ApiResponse<AiJobResponse> detail(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.detail(id, authentication.getName()));
    }

    @PostMapping("/{id}/retry")
    public ApiResponse<AiJobResponse> retry(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.retry(id, authentication.getName()));
    }
}
