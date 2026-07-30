package com.resumeai.resume.service.impl;

import com.resumeai.resume.model.BrowserImportToken;
import com.resumeai.resume.service.BrowserImportTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * RedisBrowserImportTokenService 定义对应领域对外暴露的业务能力。
 */
@Service
@RequiredArgsConstructor
public class RedisBrowserImportTokenService implements BrowserImportTokenService {
    private static final Duration TOKEN_TTL = Duration.ofHours(8);
    private static final String KEY_PREFIX = "resumeai:browser-import:v1:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redisTemplate;

    /**
     * 签发浏览器岗位导入令牌。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public BrowserImportToken issue(String username) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redisTemplate.opsForValue().set(key(token), username, TOKEN_TTL);
        return new BrowserImportToken(token, Instant.now().plus(TOKEN_TTL));
    }

    /**
     * 校验导入令牌并解析所属用户。
     *
     * @param rawToken 方法调用所需的 rawToken 参数
     * @return 方法执行结果
     */
    @Override
    public Optional<String> resolveUsername(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(redisTemplate.opsForValue().get(key(rawToken.trim())));
    }

    private String key(String token) {
        return KEY_PREFIX + sha256(token);
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
