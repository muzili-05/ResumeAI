package com.resumeai.common.security;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenVerifierTest {

    private static final String SECRET =
            "dGVzdC1vbmx5LWp3dC1zaWduaW5nLWtleS0zMi1ieXRlcy1sb25nIQ==";
    private static final String OTHER_SECRET =
            "YW5vdGhlci10ZXN0LW9ubHkta2V5LXRoYXQtaXMtMzItYnl0ZXMhIQ==";
    private static final String ISSUER = "resumeai-auth";
    private static final String AUDIENCE = "resumeai-services";

    private final JwtTokenVerifier verifier = verifier(SECRET);

    @Test
    void shouldRejectTokenWithoutLoginSessionId() {
        String token = token(
                SECRET, ISSUER, AUDIENCE, "alice",
                Instant.now().plusSeconds(60), false
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldReturnUsernameAndLoginSessionIdForValidToken() {
        String token = token(
                SECRET, ISSUER, AUDIENCE, "alice",
                Instant.now().plusSeconds(60), true
        );

        assertThat(verifier.verify(token)).contains(new LoginSession("alice", "login-1"));
    }

    @Test
    void shouldRejectExpiredToken() {
        String token = token(
                SECRET, ISSUER, AUDIENCE, "alice",
                Instant.now().minusSeconds(1), true
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectTokenSignedWithAnotherKey() {
        String token = token(
                OTHER_SECRET, ISSUER, AUDIENCE, "alice",
                Instant.now().plusSeconds(60), true
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectUnexpectedIssuer() {
        String token = token(
                SECRET, "another-issuer", AUDIENCE, "alice",
                Instant.now().plusSeconds(60), true
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectUnexpectedAudience() {
        String token = token(
                SECRET, ISSUER, "another-audience", "alice",
                Instant.now().plusSeconds(60), true
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectTokenWithoutSubject() {
        String token = token(
                SECRET, ISSUER, AUDIENCE, null,
                Instant.now().plusSeconds(60), true
        );

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectTokenWithoutExpiration() {
        SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET));
        String token = Jwts.builder()
                .subject("alice")
                .claim("sid", "login-1")
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .issuedAt(new Date())
                .signWith(key)
                .compact();

        assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    void shouldRejectMissingMalformedAndTamperedTokens() {
        String valid = token(
                SECRET, ISSUER, AUDIENCE, "alice",
                Instant.now().plusSeconds(60), true
        );
        String[] segments = valid.split("\\.");
        char replacement = segments[1].charAt(0) == 'A' ? 'B' : 'A';
        segments[1] = replacement + segments[1].substring(1);
        String tampered = String.join(".", segments);

        assertThat(verifier.verify(null)).isEmpty();
        assertThat(verifier.verify(" ")).isEmpty();
        assertThat(verifier.verify("not-a-jwt")).isEmpty();
        assertThat(verifier.verify(tampered)).isEmpty();
    }

    @Test
    void shouldRejectUnsignedToken() {
        String token = Jwts.builder()
                .subject("alice")
                .claim("sid", "login-1")
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .expiration(Date.from(Instant.now().plusSeconds(60)))
                .compact();

        assertThat(verifier.verify(token)).isEmpty();
    }

    private JwtTokenVerifier verifier(String secret) {
        JwtProperties properties = properties(secret);
        return new JwtTokenVerifier(properties, new JwtSigningKeyProvider(properties));
    }

    private JwtProperties properties(String secret) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        properties.setExpirationMs(60_000);
        properties.setIssuer(ISSUER);
        properties.setAudience(AUDIENCE);
        return properties;
    }

    private String token(
            String secret,
            String issuer,
            String audience,
            String subject,
            Instant expiration,
            boolean includeSid
    ) {
        Instant issuedAt = expiration.minusSeconds(60);
        SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
        JwtBuilder builder = Jwts.builder()
                .issuer(issuer)
                .audience().add(audience).and()
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiration));
        if (subject != null) {
            builder.subject(subject);
        }
        if (includeSid) {
            builder.claim("sid", "login-1");
        }
        return builder.signWith(key).compact();
    }
}
