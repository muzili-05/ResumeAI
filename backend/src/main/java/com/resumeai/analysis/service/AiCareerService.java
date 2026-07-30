package com.resumeai.analysis.service;

import com.resumeai.analysis.model.AiModels.InterviewEvaluation;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewQuestion;
import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.model.AiModels.ResumeOptimization;
import com.resumeai.analysis.model.AiModels.ResumeProfile;

/**
 * Exposes the AI capabilities used by the resume and interview domains.
 */
public interface AiCareerService {
    /**
     * 将简历纯文本转换为结构化资料。
     *
     * @param resumeText 从 PDF 等文件中提取的简历文本
     * @return 标准化后的简历资料
     */
    ResumeProfile parseResume(String resumeText);

    /**
     * 对比简历和岗位描述，生成匹配分析与优化建议。
     *
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     * @return 简历匹配与优化结果
     */
    ResumeOptimization optimizeResume(String resumeText, String jobDescription);

    /**
     * 根据当前模拟面试上下文生成下一道问题。
     *
     * @param request 简历、JD 和历史问答
     * @return 下一道面试题
     */
    InterviewQuestion nextQuestion(InterviewQuestionRequest request);

    /**
     * 对一轮模拟面试回答进行评分。
     *
     * @param request 当前问题、回答及面试上下文
     * @return 回答评价结果
     */
    InterviewEvaluation evaluateAnswer(InterviewEvaluationRequest request);
}
