package com.resumeai.jobapplication.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.PageResponse;
import com.resumeai.jobapplication.dto.ChangeStatusRequest;
import com.resumeai.jobapplication.dto.CreateJobApplicationRequest;
import com.resumeai.jobapplication.dto.JobApplicationQuery;
import com.resumeai.jobapplication.dto.JobApplicationResponse;
import com.resumeai.jobapplication.service.JobApplicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 投递记录接口。 */
@RestController
@RequestMapping("/api/job-applications")
@RequiredArgsConstructor
@Validated
public class JobApplicationController {
    private final JobApplicationService service;

    /** 新增投递。 */
    @PostMapping
    public ApiResponse<JobApplicationResponse> create(
            @Valid @RequestBody CreateJobApplicationRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.create(request, authentication.getName()));
    }

    /** 分页查询本人的投递。 */
    @GetMapping
    public ApiResponse<PageResponse<JobApplicationResponse>> page(
            @Valid @ModelAttribute JobApplicationQuery query,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.page(query, authentication.getName()));
    }

    /** 变更投递状态。 */
    @PutMapping("/{id}/status")
    public ApiResponse<JobApplicationResponse> changeStatus(
            @PathVariable @Positive Long id,
            @Valid @RequestBody ChangeStatusRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.changeStatus(id, request.status(), authentication.getName()));
    }
}
