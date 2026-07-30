package com.resumeai.auth.security;

import com.resumeai.common.security.JwtProperties;
import com.resumeai.common.security.JwtSigningKeyProvider;
import io.jsonwebtoken.Jwts;
import lombok.Getter;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;

/**
 * Issues access tokens for the single backend application.
 */
@Service
public class JwtTokenService {

    private final SecretKey signingKey;
    private final String issuer;
    private final String audience;

    @Getter
    private final long expirationMillis;

    /**
     * @param properties 统一 JWT 配置
     * @param signingKeyProvider 已在启动阶段校验的密钥提供器
     */
    public JwtTokenService(
            JwtProperties properties,
            JwtSigningKeyProvider signingKeyProvider
    ) {
        this.signingKey = signingKeyProvider.signingKey();
        this.expirationMillis = properties.getExpirationMs();
        this.issuer = properties.getIssuer();
        this.audience = properties.getAudience();
    }

    /**
     * 为已认证用户签发 JWT。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    public String createToken(String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("JWT subject username must not be blank");
        }

        Instant now = Instant.now();
        return Jwts.builder()
                .subject(username)
                .issuer(issuer)
                .audience().add(audience).and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(expirationMillis)))
                .signWith(signingKey)
                .compact();
    }
}
