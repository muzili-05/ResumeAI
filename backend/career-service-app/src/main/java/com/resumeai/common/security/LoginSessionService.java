package com.resumeai.common.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.keygen.Base64StringKeyGenerator;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 用 Redis 保存登录态，决定一次登录是否还有效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginSessionService {

    private static final String KEY_PREFIX = "resumeai:login:";

    /** 生成刷新令牌里的随机串，32 字节。 */
    private static final Base64StringKeyGenerator SECRET_GENERATOR =
            new Base64StringKeyGenerator(Base64.getUrlEncoder().withoutPadding(), 32);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final LoginSessionProperties properties;

    /** 登录成功后创建登录态，返回登录编号和只下发这一次的刷新令牌。 */
    public CreatedSession create(String username) {
        String sid = UUID.randomUUID().toString();
        String secret = SECRET_GENERATOR.generateKey();
        long expiresAt = System.currentTimeMillis() + properties.maxLifetime().toMillis();
        String value = toJson(new StoredSession(username, RedisRequestRateLimiter.sha256(secret), expiresAt));
        callRedis(() -> {
            redisTemplate.opsForValue().set(KEY_PREFIX + sid, value, properties.idleTimeout());
            return null;
        });
        return new CreatedSession(new LoginSession(username, sid), sid + "." + secret);
    }

    /** 登录态还在就重新计时并返回 true；已退出或闲置过期返回 false。 */
    public boolean touch(String sid) {
        return Boolean.TRUE.equals(callRedis(() -> redisTemplate.expire(KEY_PREFIX + sid, properties.idleTimeout())));
    }

    /** 校验刷新令牌并重新计时；令牌不对、登录态不存在或超过最长登录时间时返回空。 */
    public Optional<LoginSession> refresh(String refreshToken) {
        String[] parts = refreshToken.split("[.]", 2);
        if (parts.length != 2) {
            return Optional.empty();
        }
        String sid = parts[0];
        String json = callRedis(() -> redisTemplate.opsForValue().get(KEY_PREFIX + sid));
        if (json == null) {
            return Optional.empty();
        }
        StoredSession stored = fromJson(json);
        boolean valid = stored.refreshTokenHash().equals(RedisRequestRateLimiter.sha256(parts[1]))
                && System.currentTimeMillis() < stored.expiresAt();
        return valid && touch(sid) ? Optional.of(new LoginSession(stored.username(), sid)) : Optional.empty();
    }

    /** 退出登录：删除登录态，这次登录的访问令牌和刷新令牌立即失效。 */
    public void delete(String sid) {
        callRedis(() -> redisTemplate.delete(KEY_PREFIX + sid));
    }

    /** 执行 Redis 操作；Redis 不可用时返回 503 而不是 401，避免前端误以为登录失效。 */
    private <T> T callRedis(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataAccessException exception) {
            log.warn("登录态存储（Redis）异常：event=login_session_backend_failed reason={}", exception.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.LOGIN_SESSION_UNAVAILABLE);
        }
    }

    /** 把登录态转成 JSON。 */
    private String toJson(StoredSession session) {
        try {
            return objectMapper.writeValueAsString(session);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("登录态序列化失败", exception);
        }
    }

    /** 把 JSON 还原成登录态。 */
    private StoredSession fromJson(String json) {
        try {
            return objectMapper.readValue(json, StoredSession.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("登录态反序列化失败", exception);
        }
    }

    /** 新建的登录态和刷新令牌原文。 */
    public record CreatedSession(LoginSession session, String refreshToken) {
    }

    /** Redis 里保存的内容；刷新令牌只存 SHA-256，expiresAt 是最长登录时间的截止毫秒数。 */
    private record StoredSession(String username, String refreshTokenHash, long expiresAt) {
    }
}
