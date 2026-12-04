package com.resumeai.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateNicknameRequest(
        @NotBlank(message = "昵称不可为空")
        @Size(max = 32,message = "昵称不可超过32个字符")
        String nickname
) {
    public UpdateNicknameRequest {
        nickname = nickname == null ? null : nickname.trim();
    }
}
