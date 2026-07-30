package com.resumeai.common.security;

import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Base64;

/**
 * 在应用启动时解码并校验 JWT HMAC 密钥。
 *
 * <p>密钥只在启动阶段解析一次，签发器和验签器共享同一个不可变
 * {@link SecretKey}。缺失、非标准 Base64 或不足 256 bit 的密钥会让应用直接启动
 * 失败，避免服务带着弱密钥或错误配置继续运行。</p>
 */
@Component
public final class JwtSigningKeyProvider {

    private static final int MINIMUM_KEY_BYTES = 32;

    private final SecretKey signingKey;

    /**
     * 根据统一 JWT 配置创建密钥提供器。
     *
     * @param properties 已完成属性绑定的 JWT 配置
     */
    public JwtSigningKeyProvider(JwtProperties properties) {
        this.signingKey = decode(properties.getSecret());
    }

    /**
     * 返回应用内共享的 JWT 签名密钥。
     *
     * @return HMAC 签名密钥
     */
    public SecretKey signingKey() {
        return signingKey;
    }

    private SecretKey decode(String encodedSecret) {
        if (encodedSecret == null || encodedSecret.isBlank()) {
            throw new IllegalStateException(
                    "security.jwt.secret must be supplied through the JWT_SECRET environment variable"
            );
        }

        final byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(encodedSecret);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "security.jwt.secret must be standard Base64 without exposing the secret value",
                    exception
            );
        }

        if (keyBytes.length < MINIMUM_KEY_BYTES) {
            throw new IllegalStateException(
                    "security.jwt.secret must decode to at least 32 bytes"
            );
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }
}
