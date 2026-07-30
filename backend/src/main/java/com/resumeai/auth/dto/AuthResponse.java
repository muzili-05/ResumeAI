package com.resumeai.auth.dto;

/**
 * AuthResponse 封装接口返回给调用方的数据。
 */
public record AuthResponse(
        String token,
        String tokenType,
        long expiresIn
) {
}
