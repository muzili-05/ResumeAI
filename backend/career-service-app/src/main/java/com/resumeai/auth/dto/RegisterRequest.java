package com.resumeai.auth.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.resumeai.auth.security.EncryptedPasswordDeserializer;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * RegisterRequest 封装接口请求参数并声明输入校验规则。
 */
public record RegisterRequest(
        @NotBlank(message = "用户名不能为空")
        @Size(min = 3, max = 64, message = "用户名长度必须在 3 到 64 个字符之间")
        @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "用户名只能包含字母、数字、点、下划线和短横线")
        String username,
        @NotBlank(message = "密码不能为空")
        @Size(min = 6, max = 72, message = "密码长度必须在 6 到 72 个字符之间")
        @JsonDeserialize(using = EncryptedPasswordDeserializer.class)
        String password,
        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱不能超过 128 个字符") String email
) {
}
