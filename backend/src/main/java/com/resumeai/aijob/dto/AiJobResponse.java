package com.resumeai.aijob.dto;

import com.resumeai.analysisclient.AnalysisModels;

import java.time.LocalDateTime;

/**
 * AI 后台任务查询结果。
 *
 * @param id 任务编号
 * @param jobType 任务类型
 * @param resumeId 简历编号
 * @param agentRunId 对应的 Agent Run 编号
 * @param status 任务状态
 * @param result 成功后的分析结果
 * @param resultSource 结果来源
 * @param errorCode 失败错误码
 * @param errorMessage 失败原因
 * @param retryCount 人工重试次数
 * @param latencyMs 最近一次执行耗时
 * @param createdAt 创建时间
 * @param updatedAt 更新时间
 */
public record AiJobResponse(
        Long id,
        String jobType,
        Long resumeId,
        Long agentRunId,
        String status,
        AnalysisModels.ResumeOptimization result,
        String resultSource,
        String errorCode,
        String errorMessage,
        int retryCount,
        Long latencyMs,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    /**
     * 兼容仅构造 A0 响应的测试和调用者。
     */
    public AiJobResponse(
            Long id,
            String jobType,
            Long resumeId,
            String status,
            AnalysisModels.ResumeOptimization result,
            String resultSource,
            String errorCode,
            String errorMessage,
            int retryCount,
            Long latencyMs,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this(
                id,
                jobType,
                resumeId,
                null,
                status,
                result,
                resultSource,
                errorCode,
                errorMessage,
                retryCount,
                latencyMs,
                createdAt,
                updatedAt
        );
    }
}
