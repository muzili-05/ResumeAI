package com.resumeai.interview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * SubmitAnswerRequest 封装接口请求参数并声明输入校验规则。
 */
public record SubmitAnswerRequest(
        @NotBlank(message = "回答不能为空")
        @Pattern(
                regexp = "(?s)^(?=(?:[^\\p{L}\\p{N}]*[\\p{L}\\p{N}]){10}).*$",
                message = "回答至少需要包含 10 个有效文字或数字"
        )
        @Size(max = 10000, message = "回答不能超过 10000 个字符") String answer
) {
}
