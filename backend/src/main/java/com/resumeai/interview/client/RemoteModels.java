package com.resumeai.interview.client;

import java.util.List;

/**
 * RemoteModels 集中定义模块间调用使用的数据模型。
 */
public final class RemoteModels {
    private RemoteModels() {
    }

    /**
     * @param id 简历编号
     * @param originalFilename 原始文件名
     * @param storedFilename 存储文件名
     * @param extractedText 提取文本
     * @param parsedProfile 结构化资料 JSON
     * @param status 解析状态
     * @param errorMessage 失败原因
     * @param createdAt 创建时间
     * @param updatedAt 更新时间
     */
    public record ResumeDetail(
            Long id, String originalFilename, String storedFilename, String extractedText,
            String parsedProfile, String status, String errorMessage, String createdAt, String updatedAt
    ) {
    }

    /**
     * @param question 历史问题
     * @param answer 历史回答
     * @param score 历史得分
     * @param feedback 历史反馈
     */
    public record TurnContext(String question, String answer, Integer score, String feedback) {
    }

    /**
     * @param resumeText 简历纯文本
     * @param jobDescription 目标 JD
     * @param history 历史问答
     */
    public record QuestionRequest(String resumeText, String jobDescription, List<TurnContext> history) {
    }

    /**
     * @param question 问题正文
     * @param focusArea 考察方向
     * @param reason 出题原因
     * @param source 分析来源
     */
    public record QuestionResponse(String question, String focusArea, String reason, String source) {
    }

    /**
     * @param resumeText 简历纯文本
     * @param jobDescription 目标 JD
     * @param question 当前问题
     * @param answer 当前回答
     * @param history 历史问答
     */
    public record EvaluationRequest(
            String resumeText, String jobDescription, String question, String answer, List<TurnContext> history
    ) {
    }

    /**
     * @param score 回答分数
     * @param feedback 综合反馈
     * @param strengths 回答优点
     * @param improvements 改进建议
     * @param followUpHint 追问提示
     * @param source 分析来源
     */
    public record EvaluationResponse(
            int score, String feedback, List<String> strengths, List<String> improvements,
            String followUpHint, String source
    ) {
    }
}
