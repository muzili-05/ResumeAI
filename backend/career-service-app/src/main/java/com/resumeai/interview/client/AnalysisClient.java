package com.resumeai.interview.client;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.aicontract.AiModels;
import com.resumeai.aiclient.CareerAiGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * AnalysisClient 隔离当前模块与其他能力模块之间的调用契约。
 */
@Component("interviewAnalysisClient")
@RequiredArgsConstructor
public class AnalysisClient {

    private final CareerAiGateway aiGateway;

    /**
     * 生成下一道模拟面试题。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    public ApiResponse<RemoteModels.QuestionResponse> question(RemoteModels.QuestionRequest request) {
        var result = aiGateway.question(new AiModels.InterviewQuestionRequest(
                request.resumeText(),
                request.jobDescription(),
                request.history().stream().map(this::toAnalysisContext).toList()
        ));
        return ApiResponse.ok(new RemoteModels.QuestionResponse(
                result.question(), result.focusArea(), result.reason(), result.source()
        ));
    }

    /**
     * 评价一轮模拟面试回答。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    public ApiResponse<RemoteModels.EvaluationResponse> evaluate(RemoteModels.EvaluationRequest request) {
        var result = aiGateway.evaluate(new AiModels.InterviewEvaluationRequest(
                request.resumeText(),
                request.jobDescription(),
                request.question(),
                request.answer(),
                request.history().stream().map(this::toAnalysisContext).toList()
        ));
        return ApiResponse.ok(new RemoteModels.EvaluationResponse(
                result.score(),
                result.feedback(),
                result.strengths(),
                result.improvements(),
                result.followUpHint(),
                result.source()
        ));
    }

    private AiModels.InterviewTurnContext toAnalysisContext(RemoteModels.TurnContext context) {
        return new AiModels.InterviewTurnContext(
                context.question(), context.answer(), context.score(), context.feedback()
        );
    }
}
