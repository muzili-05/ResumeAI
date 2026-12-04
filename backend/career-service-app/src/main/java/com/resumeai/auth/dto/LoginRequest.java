package com.resumeai.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.resumeai.auth.security.EncryptedPasswordDeserializer;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * LoginRequest 封装接口请求参数并声明输入校验规则。
 */
public record LoginRequest(
        @NotBlank(message = "用户名不能为空")
        @Size(max = 64, message = "用户名不能超过 64 个字符")
        String username,
        @NotBlank(message = "密码不能为空")
        @Size(max = 72, message = "密码不能超过 72 个字符")
        @JsonDeserialize(using = EncryptedPasswordDeserializer.class)
        String password
) {
}
