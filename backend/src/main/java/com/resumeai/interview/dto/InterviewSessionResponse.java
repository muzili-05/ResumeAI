package com.resumeai.interview.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * InterviewSessionResponse 封装接口返回给调用方的数据。
 */
public record InterviewSessionResponse(
        Long id,
        Long resumeId,
        String jobDescription,
        String status,
        String currentQuestion,
        BigDecimal overallScore,
        String summary,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        List<InterviewTurnResponse> turns
) {
}
