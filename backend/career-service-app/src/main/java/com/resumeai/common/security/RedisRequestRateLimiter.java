package com.resumeai.common.security;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 使用 Redis 原子 INCR + EXPIRE 实现固定窗口计数。
 *
 * <p>限流键只包含主体的 SHA-256，不把用户名、IP、Token 或业务正文写入 Redis。</p>
 */
@Service
@RequiredArgsConstructor
public class RedisRequestRateLimiter {
    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('INCR', KEYS[1]); "
                    + "if current == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; "
                    + "return current;",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    public boolean tryAcquire(String scope, String subject, int maximum, int windowSeconds) {
        String key = "resumeai:rate-limit:" + scope + ":" + sha256(subject);
        Long current = redisTemplate.execute(
                INCREMENT_SCRIPT,
                List.of(key),
                Integer.toString(windowSeconds)
        );
        return current != null && current <= maximum;
    }

    /** 计算 SHA-256 的十六进制串，包内的登录态也用它。 */
    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", exception);
        }
    }
}
