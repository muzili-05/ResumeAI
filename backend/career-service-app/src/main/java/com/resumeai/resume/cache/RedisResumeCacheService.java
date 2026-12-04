package com.resumeai.resume.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aicontract.AiModels;
import com.resumeai.resume.config.ResumeCacheProperties;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * RedisResumeCacheService 定义对应领域对外暴露的业务能力。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RedisResumeCacheService implements ResumeCacheService {
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ResumeCacheKeyFactory keyFactory;
    private final ResumeCacheProperties properties;

    /**
     * 从缓存读取简历详情。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     * @return 方法执行结果
     */
    @Override
    public Optional<ResumeDetail> getDetail(String username, Long resumeId) {
        return read(keyFactory.detailKey(username, resumeId), ResumeDetail.class, "detail");
    }

    /**
     * 将简历详情写入缓存。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param detail 方法调用所需的 detail 参数
     */
    @Override
    public void putDetail(String username, ResumeDetail detail) {
        if (detail.status() == ResumeStatus.PROCESSING) {
            return;
        }
        write(
                keyFactory.detailKey(username, detail.id()),
                detail,
                properties.getDetailTtl(),
                "detail"
        );
    }

    /**
     * 删除指定简历详情缓存。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     */
    @Override
    public void evictDetail(String username, Long resumeId) {
        if (!properties.isEnabled()) {
            return;
        }
        String key = keyFactory.detailKey(username, resumeId);
        try {
            redisTemplate.delete(key);
        } catch (DataAccessException exception) {
            log.warn("Redis 详情缓存删除失败，业务数据仍以 MySQL 为准：key={}", key, exception);
        }
    }

    /**
     * 从缓存读取简历优化结果。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     *
     * @param resumeUpdatedAt 方法调用所需的 resumeUpdatedAt 参数
     *
     * @param jobDescription 方法调用所需的 jobDescription 参数
     * @return 方法执行结果
     */
    @Override
    public Optional<AiModels.ResumeOptimization> getOptimization(
            String username,
            Long resumeId,
            LocalDateTime resumeUpdatedAt,
            String jobDescription
    ) {
        return read(
                keyFactory.optimizationKey(username, resumeId, resumeUpdatedAt, jobDescription),
                AiModels.ResumeOptimization.class,
                "optimization"
        );
    }

    /**
     * 将简历优化结果写入缓存。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     *
     * @param resumeUpdatedAt 方法调用所需的 resumeUpdatedAt 参数
     *
     * @param jobDescription 方法调用所需的 jobDescription 参数
     *
     * @param optimization 方法调用所需的 optimization 参数
     */
    @Override
    public void putOptimization(
            String username,
            Long resumeId,
            LocalDateTime resumeUpdatedAt,
            String jobDescription,
            AiModels.ResumeOptimization optimization
    ) {
        write(
                keyFactory.optimizationKey(username, resumeId, resumeUpdatedAt, jobDescription),
                optimization,
                properties.getOptimizationTtl(),
                "optimization"
        );
    }

    private <T> Optional<T> read(String key, Class<T> type, String cacheName) {
        if (!properties.isEnabled()) {
            return Optional.empty();
        }
        try {
            String json = redisTemplate.opsForValue().get(key);
            if (json == null) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, type));
        } catch (JsonProcessingException exception) {
            log.warn("{} 缓存值无效，删除该缓存：key={}", cacheName, key, exception);
            evictCorruptedValue(key);
            return Optional.empty();
        } catch (DataAccessException exception) {
            log.warn("Redis {} 缓存读取失败，回源查询：key={}", cacheName, key, exception);
            return Optional.empty();
        }
    }

    private void write(String key, Object value, Duration baseTtl, String cacheName) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(value);
            int valueBytes = json.getBytes(StandardCharsets.UTF_8).length;
            if (valueBytes > properties.getMaxValueBytes()) {
                log.debug(
                        "{} 缓存值过大，跳过写入：key={}, bytes={}, limit={}",
                        cacheName,
                        key,
                        valueBytes,
                        properties.getMaxValueBytes()
                );
                return;
            }
            redisTemplate.opsForValue().set(key, json, ttlWithJitter(baseTtl));
        } catch (JsonProcessingException exception) {
            log.warn("{} 缓存值序列化失败：key={}", cacheName, key, exception);
        } catch (DataAccessException exception) {
            log.warn("Redis {} 缓存写入失败，不影响本次响应：key={}", cacheName, key, exception);
        }
    }

    private Duration ttlWithJitter(Duration baseTtl) {
        long jitterMillis = properties.getTtlJitter().toMillis();
        if (jitterMillis == 0) {
            return baseTtl;
        }
        long addedMillis = ThreadLocalRandom.current().nextLong(jitterMillis + 1);
        return baseTtl.plusMillis(addedMillis);
    }

    private void evictCorruptedValue(String key) {
        try {
            redisTemplate.delete(key);
        } catch (DataAccessException exception) {
            log.debug("删除损坏的 Redis 缓存值失败：key={}", key, exception);
        }
    }
}
