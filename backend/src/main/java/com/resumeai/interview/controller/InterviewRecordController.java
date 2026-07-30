package com.resumeai.interview.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.interview.dto.CreateInterviewRecordRequest;
import com.resumeai.interview.dto.InterviewRecordResponse;
import com.resumeai.interview.service.InterviewRecordService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * InterviewRecordController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/interviews")
public class InterviewRecordController {
    private final InterviewRecordService interviewRecordService;

    /**
     * 创建业务记录。
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping
    public ApiResponse<InterviewRecordResponse> create(
            @Valid @RequestBody CreateInterviewRecordRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(interviewRecordService.create(request, authentication.getName()));
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping
    public ApiResponse<List<InterviewRecordResponse>> list(Authentication authentication) {
        return ApiResponse.ok(interviewRecordService.list(authentication.getName()));
    }
}
