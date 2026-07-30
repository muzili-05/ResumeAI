package com.resumeai.interview.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.interview.dto.InterviewSessionResponse;
import com.resumeai.interview.dto.StartInterviewRequest;
import com.resumeai.interview.dto.SubmitAnswerRequest;
import com.resumeai.interview.service.MockInterviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * MockInterviewController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/interviews/sessions")
@Validated
public class MockInterviewController {
    private final MockInterviewService mockInterviewService;

    /**
     * 创建并启动一场模拟面试。
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping
    public ApiResponse<InterviewSessionResponse> start(
            @Valid @RequestBody StartInterviewRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(mockInterviewService.start(request, authentication.getName()));
    }

    /**
     * 提交当前问题的回答并推进面试流程。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping("/{id}/answers")
    public ApiResponse<InterviewSessionResponse> answer(
            @PathVariable @Positive Long id,
            @Valid @RequestBody SubmitAnswerRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(mockInterviewService.answer(id, request.answer(), authentication.getName()));
    }

    /**
     * 提前结束模拟面试并汇总得分。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping("/{id}/finish")
    public ApiResponse<InterviewSessionResponse> finish(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(mockInterviewService.finish(id, authentication.getName()));
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping
    public ApiResponse<List<InterviewSessionResponse>> list(Authentication authentication) {
        return ApiResponse.ok(mockInterviewService.list(authentication.getName()));
    }

    /**
     * 查询当前用户拥有的指定资源详情。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping("/{id}")
    public ApiResponse<InterviewSessionResponse> detail(
            @PathVariable @Positive Long id,
            Authentication authentication
    ) {
        return ApiResponse.ok(mockInterviewService.detail(id, authentication.getName()));
    }
}
