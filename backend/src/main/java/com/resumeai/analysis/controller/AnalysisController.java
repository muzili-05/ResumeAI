package com.resumeai.analysis.controller;

import com.resumeai.analysis.model.AiModels.InterviewEvaluation;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewQuestion;
import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.model.AiModels.LegacyScoreResult;
import com.resumeai.analysis.model.AiModels.ResumeOptimization;
import com.resumeai.analysis.model.AiModels.ResumeOptimizeRequest;
import com.resumeai.analysis.model.AiModels.ResumeParseRequest;
import com.resumeai.analysis.model.AiModels.ResumeProfile;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 对外提供简历分析、岗位匹配和模拟面试相关的 AI 接口。
 *
 * <p>该控制器只负责参数校验、调用业务服务以及封装统一响应，
 * 不直接处理 Prompt、HTTP 调用或 JSON 容错。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/analysis")
public class AnalysisController {
    private final AiCareerService aiCareerService;

    /**
     * 将已经提取的简历文本解析为结构化资料。
     *
     * @param request 包含简历纯文本的请求
     * @return 职业概述、技能、经历、教育背景和亮点
     */
    @PostMapping("/resume/parse")
    public ApiResponse<ResumeProfile> parse(@Valid @RequestBody ResumeParseRequest request) {
        return ApiResponse.ok(aiCareerService.parseResume(request.resumeText()));
    }

    /**
     *
     * @param request
     * @return
     */
    /**
     * 根据目标岗位 JD 计算简历匹配度并生成优化建议。
     *
     * @param request 简历文本和目标岗位描述
     * @return 匹配分数、匹配技能、缺失技能及修改建议
     */
    @PostMapping("/resume/optimize")
    public ApiResponse<ResumeOptimization> optimize(@Valid @RequestBody ResumeOptimizeRequest request) {
        return ApiResponse.ok(aiCareerService.optimizeResume(request.resumeText(), request.jobDescription()));
    }

    /**
     * 根据简历、JD 和历史问答生成下一道面试题。
     *
     * @param request 当前模拟面试上下文
     * @return 下一道问题、考察方向和出题原因
     */
    @PostMapping("/interview/question")
    public ApiResponse<InterviewQuestion> question(@Valid @RequestBody InterviewQuestionRequest request) {
        return ApiResponse.ok(aiCareerService.nextQuestion(request));
    }

    /**
     * 评价当前面试回答并给出改进建议。
     *
     * @param request 问题、回答、简历、JD 和历史问答
     * @return 回答分数、反馈、优点和可改进项
     */
    @PostMapping("/interview/evaluate")
    public ApiResponse<InterviewEvaluation> evaluate(@Valid @RequestBody InterviewEvaluationRequest request) {
        return ApiResponse.ok(aiCareerService.evaluateAnswer(request));
    }

    /**
     * 为旧版调用方提供精简的简历匹配评分结果。
     *
     * <p>内部复用完整的简历优化能力，只返回旧页面需要的字段。</p>
     *
     * @param request 简历文本和目标岗位描述
     * @return 兼容旧版页面的评分结果
     */
    @PostMapping("/score")
    public ApiResponse<LegacyScoreResult> score(@Valid @RequestBody ResumeOptimizeRequest request) {
        ResumeOptimization result = aiCareerService.optimizeResume(request.resumeText(), request.jobDescription());
        return ApiResponse.ok(new LegacyScoreResult(
                result.score(),
                result.matchedSkills(),
                result.missingSkills(),
                result.suggestions()
        ));
    }
}
