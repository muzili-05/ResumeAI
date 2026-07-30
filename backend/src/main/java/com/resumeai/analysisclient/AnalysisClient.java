package com.resumeai.analysisclient;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.analysis.service.AiCareerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * AnalysisClient 隔离当前模块与其他能力模块之间的调用契约。
 */
@Component("resumeAnalysisClient")
@RequiredArgsConstructor
public class AnalysisClient {
    private final AiCareerService aiCareerService;

    /**
     * 解析输入数据并返回结构化结果。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    public ApiResponse<AnalysisModels.ResumeProfile> parse(AnalysisModels.ResumeParseRequest request) {
        var result = aiCareerService.parseResume(request.resumeText());
        return ApiResponse.ok(new AnalysisModels.ResumeProfile(
                result.professionalSummary(),
                result.skills(),
                result.experiences(),
                result.education(),
                result.highlights(),
                result.source()
        ));
    }

    /**
     * 根据目标岗位描述生成简历优化结果。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    public ApiResponse<AnalysisModels.ResumeOptimization> optimize(AnalysisModels.ResumeOptimizeRequest request) {
        var result = aiCareerService.optimizeResume(request.resumeText(), request.jobDescription());
        return ApiResponse.ok(new AnalysisModels.ResumeOptimization(
                result.score(),
                result.matchedSkills(),
                result.missingSkills(),
                result.optimizedSummary(),
                result.rewrittenHighlights(),
                result.suggestions(),
                result.source()
        ));
    }
}
