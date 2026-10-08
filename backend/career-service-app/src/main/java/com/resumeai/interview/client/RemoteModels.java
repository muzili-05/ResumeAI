package com.resumeai.interview.client;

/**
 * 面试模块读取简历模块时使用的数据模型；AI 出题与评分直接使用内部契约 {@code AiModels}。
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
}
