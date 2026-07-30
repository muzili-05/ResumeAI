package com.resumeai.interview.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * StartInterviewRequest 封装接口请求参数并声明输入校验规则。
 */
public record StartInterviewRequest(
        @NotNull(message = "请选择简历") Long resumeId,
        @NotBlank(message = "岗位 JD 不能为空")
        @Size(max = 20000, message = "岗位 JD 不能超过 20000 个字符") String jobDescription
) {
}
