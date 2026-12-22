package com.resumeai.auth.dto;

import java.time.LocalDateTime;

/**
 * 当前用户的个人资料。
 */
public record UserProfileResponse(String username, String nickname, String email, LocalDateTime createdAt) {
}
