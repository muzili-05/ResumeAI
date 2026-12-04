package com.resumeai.auth.dto;

/**
 * 登录密码加密用的 RSA 公钥（SPKI，Base64）。
 */
public record PublicKeyResponse(String publicKey) {
}
