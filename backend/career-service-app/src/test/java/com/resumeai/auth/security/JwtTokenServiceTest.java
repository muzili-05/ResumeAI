package com.resumeai.auth.security;

import com.resumeai.common.security.JwtProperties;
import com.resumeai.common.security.JwtSigningKeyProvider;
import com.resumeai.common.security.JwtTokenVerifier;
import com.resumeai.common.security.LoginSession;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private static final String SECRET =
            "dGVzdC1vbmx5LWp3dC1zaWduaW5nLWtleS0zMi1ieXRlcy1sb25nIQ==";
    private static final String ISSUER = "resumeai-auth";
    private static final String AUDIENCE = "resumeai-services";

    @Test
    void issuedTokenShouldRemainValidAcrossIndependentApplicationInstances() {
        JwtProperties issuerProperties = properties();
        JwtTokenService tokenService = new JwtTokenService(
                issuerProperties,
                new JwtSigningKeyProvider(issuerProperties)
        );

        // 使用另一套独立对象模拟重启后的 JVM 或负载均衡中的第二个实例。
        JwtProperties verifierProperties = properties();
        JwtTokenVerifier verifier = new JwtTokenVerifier(
                verifierProperties,
                new JwtSigningKeyProvider(verifierProperties)
        );

        String token = tokenService.createToken("alice", "login-1");

        assertThat(verifier.verify(token)).contains(new LoginSession("alice", "login-1"));
        assertThat(tokenService.getExpirationMillis()).isEqualTo(60_000);
    }

    @Test
    void issuedTokenShouldContainLoginSessionId() {
        JwtProperties properties = properties();
        JwtSigningKeyProvider keyProvider = new JwtSigningKeyProvider(properties);
        JwtTokenService tokenService = new JwtTokenService(properties, keyProvider);

        String token = tokenService.createToken("alice", "login-1");
        Claims claims = Jwts.parser()
                .verifyWith(keyProvider.signingKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();

        assertThat(claims.get("sid")).isEqualTo("login-1");
    }

    @Test
    void shouldRejectBlankUsernameBeforeSigning() {
        JwtProperties properties = properties();
        JwtTokenService tokenService = new JwtTokenService(
                properties,
                new JwtSigningKeyProvider(properties)
        );

        assertThatThrownBy(() -> tokenService.createToken(" ", "login-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("用户名");
    }

    private JwtProperties properties() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        properties.setExpirationMs(60_000);
        properties.setIssuer(ISSUER);
        properties.setAudience(AUDIENCE);
        return properties;
    }
}
