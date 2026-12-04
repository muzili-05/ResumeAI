package com.resumeai.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SignatureException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Optional;

/**
 * 校验本应用签发的访问令牌；只验不签，业务服务只需要验证调用方带来的令牌。
 */
@Component
@Slf4j
public class JwtTokenVerifier {

    private final SecretKey signingKey;
    private final String issuer;
    private final String audience;

    /**
     * @param properties 统一 JWT 配置
     * @param signingKeyProvider 已在启动阶段校验的密钥提供器
     */
    public JwtTokenVerifier(
            JwtProperties properties,
            JwtSigningKeyProvider signingKeyProvider
    ) {
        this.signingKey = signingKeyProvider.signingKey();
        this.issuer = properties.getIssuer();
        this.audience = properties.getAudience();
    }

    /**
     * 校验 JWT 并提取用户名和登录编号；没有登录编号的旧令牌视为无效。
     *
     * @param token 方法调用所需的 token 参数
     * @return 方法执行结果
     */
    public Optional<LoginSession> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }

        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(issuer)
                    .requireAudience(audience)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (claims.getExpiration() == null) {
                log.debug("令牌校验失败，缺少过期时间：event=jwt_validation_failed reason=expiration_missing");
                return Optional.empty();
            }
            String username = claims.getSubject();
            String sid = claims.get("sid", String.class);
            return username == null || username.isBlank() || sid == null
                    ? Optional.empty()
                    : Optional.of(new LoginSession(username, sid));
        } catch (SignatureException exception) {
            // 不记录 Token 本身，避免凭据进入日志。
            log.warn("令牌校验失败，签名无效：event=jwt_validation_failed reason=signature_invalid");
            return Optional.empty();
        } catch (ExpiredJwtException exception) {
            log.debug("令牌校验失败，已过期：event=jwt_validation_failed reason=expired");
            return Optional.empty();
        } catch (JwtException | IllegalArgumentException exception) {
            log.debug(
                    "令牌校验失败：event=jwt_validation_failed reason={}",
                    exception.getClass().getSimpleName()
            );
            return Optional.empty();
        }
    }
}
