package com.resumeai.interview.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * InterviewRecordResponse 封装接口返回给调用方的数据。
 */
public record InterviewRecordResponse(
        Long id,
        Long resumeId,
        String question,
        String answer,
        BigDecimal score,
        String feedback,
        LocalDateTime createTime
) {
}
