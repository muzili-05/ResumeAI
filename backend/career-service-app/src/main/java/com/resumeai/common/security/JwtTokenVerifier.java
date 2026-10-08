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
 * Verifies access tokens issued by this application's authentication package.
 *
 * <p>This component intentionally exposes no token-signing operation. Business
 * services only need to verify credentials presented by callers.</p>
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
     * 校验 JWT 并提取用户名。
     *
     * @param token 方法调用所需的 token 参数
     * @return 方法执行结果
     */
    public Optional<String> getUsername(String token) {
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
                log.debug("event=jwt_validation_failed reason=expiration_missing");
                return Optional.empty();
            }
            String username = claims.getSubject();
            return username == null || username.isBlank()
                    ? Optional.empty()
                    : Optional.of(username);
        } catch (SignatureException exception) {
            // 不记录 Token 本身，避免凭据进入日志。
            log.warn("event=jwt_validation_failed reason=signature_invalid");
            return Optional.empty();
        } catch (ExpiredJwtException exception) {
            log.debug("event=jwt_validation_failed reason=expired");
            return Optional.empty();
        } catch (JwtException | IllegalArgumentException exception) {
            log.debug(
                    "event=jwt_validation_failed reason={}",
                    exception.getClass().getSimpleName()
            );
            return Optional.empty();
        }
    }
}
