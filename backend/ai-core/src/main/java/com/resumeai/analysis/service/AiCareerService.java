package com.resumeai.analysis.service;

import com.resumeai.aicontract.AiModels.InterviewEvaluation;
import com.resumeai.aicontract.AiModels.InterviewEvaluationRequest;
import com.resumeai.aicontract.AiModels.InterviewQuestion;
import com.resumeai.aicontract.AiModels.InterviewQuestionRequest;
import com.resumeai.aicontract.AiModels.ResumeOptimization;
import com.resumeai.aicontract.AiModels.ResumeProfile;

/**
 * 向简历和模拟面试模块提供 AI 能力。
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
     * @param knowledgeOwner 可参考谁的个人资料，为空时只参考公共资料
     * @return 简历匹配与优化结果
     */
    ResumeOptimization optimizeResume(String resumeText, String jobDescription, String knowledgeOwner);

    /** 只参考公共资料的简历优化。 */
    default ResumeOptimization optimizeResume(String resumeText, String jobDescription) {
        return optimizeResume(resumeText, jobDescription, null);
    }

    /**
     * 根据当前模拟面试上下文生成下一道问题。
     *
     * @param request 简历、JD 和历史问答
     * @param knowledgeOwner 可参考谁的个人资料，为空时只参考公共资料
     * @return 下一道面试题
     */
    InterviewQuestion nextQuestion(InterviewQuestionRequest request, String knowledgeOwner);

    /** 只参考公共资料的出题。 */
    default InterviewQuestion nextQuestion(InterviewQuestionRequest request) {
        return nextQuestion(request, null);
    }

    /**
     * 对一轮模拟面试回答进行评分。
     *
     * @param request 当前问题、回答及面试上下文
     * @param knowledgeOwner 可参考谁的个人资料，为空时只参考公共资料
     * @return 回答评价结果
     */
    InterviewEvaluation evaluateAnswer(InterviewEvaluationRequest request, String knowledgeOwner);

    /** 只参考公共资料的评分。 */
    default InterviewEvaluation evaluateAnswer(InterviewEvaluationRequest request) {
        return evaluateAnswer(request, null);
    }
}
