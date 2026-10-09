package com.resumeai.interview.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.interview.dto.InterviewSessionResponse;
import com.resumeai.interview.dto.StartInterviewRequest;
import com.resumeai.interview.dto.SubmitAnswerRequest;
import com.resumeai.interview.service.MockInterviewService;
import com.resumeai.observability.ResumeAiMetrics;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RejectedExecutionException;

/**
 * MockInterviewController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequestMapping("/api/interviews/sessions")
@Validated
public class MockInterviewController {
    private final MockInterviewService mockInterviewService;
    private final ResumeAiMetrics metrics;
    private final Executor answerExecutor;

    public MockInterviewController(MockInterviewService mockInterviewService) {
        this(mockInterviewService, null, ForkJoinPool.commonPool());
    }

    @Autowired
    public MockInterviewController(
            MockInterviewService mockInterviewService,
            ResumeAiMetrics metrics,
            @Qualifier("interviewAnswerExecutor") Executor answerExecutor
    ) {
        this.mockInterviewService = mockInterviewService;
        this.metrics = metrics;
        this.answerExecutor = answerExecutor;
    }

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
     * 以 SSE 推送回答处理阶段和最终结果，前端可在长耗时 AI 调用期间即时显示状态。
     */
    @PostMapping(value = "/{id}/answers/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter answerStream(
            @PathVariable @Positive Long id,
            @Valid @RequestBody SubmitAnswerRequest request,
            Authentication authentication
    ) {
        SseEmitter emitter = new SseEmitter(60_000L);
        if (metrics != null) metrics.sseRequest("accepted");
        // 回答评估在专用有界线程池执行，并带上当前请求标识；线程池已满时返回 busy 事件。
        Runnable task = RequestIdContext.propagate(() -> {
            try {
                emitter.send(SseEmitter.event().name("status").data("processing"));
                InterviewSessionResponse result = mockInterviewService.answer(id, request.answer(), authentication.getName());
                emitter.send(SseEmitter.event().name("result").data(ApiResponse.ok(result)));
                emitter.complete();
            } catch (Exception exception) {
                if (metrics != null) metrics.sseRequest("error");
                try { emitter.send(SseEmitter.event().name("error").data("answer_failed")); } catch (Exception ignored) { }
                emitter.completeWithError(exception);
            }
        });
        try {
            CompletableFuture.runAsync(task, answerExecutor);
        } catch (RejectedExecutionException rejected) {
            if (metrics != null) metrics.sseRequest("rejected");
            try { emitter.send(SseEmitter.event().name("error").data("busy")); } catch (Exception ignored) { }
            emitter.complete();
        }
        emitter.onTimeout(emitter::complete);
        return emitter;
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
