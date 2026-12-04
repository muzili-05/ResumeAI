package com.resumeai.aijob.dto;

import java.time.LocalDateTime;

/**
 * 分析记录列表中的一条摘要，不含完整分析结果。
 *
 * @param id 任务编号
 * @param status 任务状态
 * @param score 匹配分，未成功时为空
 * @param jobTitle JD 开头，最多 40 字
 * @param resultSource 结果来源
 * @param createdAt 创建时间
 */
public record AiJobSummaryResponse(
        Long id,
        String status,
        Integer score,
        String jobTitle,
        String resultSource,
        LocalDateTime createdAt
) {
}
