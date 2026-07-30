package com.resumeai.interview.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * CreateInterviewRecordRequest 封装接口请求参数并声明输入校验规则。
 */
public record CreateInterviewRecordRequest(
        @Positive(message = "简历 ID 必须大于 0") Long resumeId,
        @NotBlank(message = "面试问题不能为空")
        @Size(max = 20000, message = "面试问题不能超过 20000 个字符") String question,
        @Size(max = 20000, message = "回答不能超过 20000 个字符") String answer,
        @DecimalMin(value = "0.0", message = "评分不能小于 0")
        @DecimalMax(value = "100.0", message = "评分不能大于 100") BigDecimal score,
        @Size(max = 20000, message = "反馈不能超过 20000 个字符") String feedback
) {
}
