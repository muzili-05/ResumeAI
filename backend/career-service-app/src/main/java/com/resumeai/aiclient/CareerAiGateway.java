package com.resumeai.aiclient;

import com.resumeai.aicontract.AiModels;
import com.resumeai.aicontract.KnowledgeIndexRequest;
import com.resumeai.aicontract.RagSearchResult;

import java.util.List;

/** 业务模块只依赖该稳定契约，不直接依赖本地 Prompt、RAG 或模型实现；username 决定能参考谁的个人资料，必须取自登录身份。 */
public interface CareerAiGateway {
    AiModels.ResumeProfile parse(AiModels.ResumeParseRequest request);
    AiModels.ResumeOptimization optimize(AiModels.ResumeOptimizeRequest request, String username);
    AiModels.InterviewQuestion question(AiModels.InterviewQuestionRequest request, String username);
    AiModels.InterviewEvaluation evaluate(AiModels.InterviewEvaluationRequest request, String username);
    List<RagSearchResult> search(String query, Integer topK, String username);

    /** 用户文档入库，返回片段数。 */
    int indexKnowledge(KnowledgeIndexRequest request);

    /** 删除用户文档的向量，重复删除不报错。 */
    void deleteKnowledge(Long documentId);
}
