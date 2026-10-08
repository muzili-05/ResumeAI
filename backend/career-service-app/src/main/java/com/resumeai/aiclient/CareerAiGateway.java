package com.resumeai.aiclient;

import com.resumeai.aicontract.AiModels;
import com.resumeai.aicontract.RagSearchResult;

import java.util.List;

/** 业务模块只依赖该稳定契约，不直接依赖本地 Prompt、RAG 或模型实现。 */
public interface CareerAiGateway {
    AiModels.ResumeProfile parse(AiModels.ResumeParseRequest request);
    AiModels.ResumeOptimization optimize(AiModels.ResumeOptimizeRequest request);
    AiModels.InterviewQuestion question(AiModels.InterviewQuestionRequest request);
    AiModels.InterviewEvaluation evaluate(AiModels.InterviewEvaluationRequest request);
    List<RagSearchResult> search(String query, Integer topK);
}
