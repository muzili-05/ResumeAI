package com.resumeai.interview.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * InterviewTurnResponse 封装接口返回给调用方的数据。
 */
public record InterviewTurnResponse(
        Long id,
        int turnNo,
        String question,
        String answer,
        int score,
        String feedback,
        List<String> strengths,
        List<String> improvements,
        String evaluationSource,
        LocalDateTime createTime
) {
}
