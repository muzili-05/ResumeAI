package com.resumeai.resume.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.resume.config.ResumeCacheProperties;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisResumeCacheServiceTest {
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private ObjectMapper objectMapper;
    private RedisResumeCacheService cacheService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        objectMapper = new ObjectMapper().findAndRegisterModules();

        ResumeCacheProperties properties = new ResumeCacheProperties();
        properties.setDetailTtl(Duration.ofMinutes(10));
        properties.setOptimizationTtl(Duration.ofMinutes(30));
        properties.setTtlJitter(Duration.ZERO);
        properties.setMaxValueBytes(256 * 1024);
        ResumeCacheKeyFactory keyFactory = new ResumeCacheKeyFactory(properties);
        cacheService = new RedisResumeCacheService(
                redisTemplate,
                objectMapper,
                keyFactory,
                properties
        );
    }

    @Test
    void shouldRoundTripTerminalResumeDetail() throws Exception {
        ResumeDetail detail = detail(ResumeStatus.PARSED);
        String json = objectMapper.writeValueAsString(detail);
        when(valueOperations.get(anyString())).thenReturn(json);

        assertThat(cacheService.getDetail("alice", 42L)).contains(detail);

        cacheService.putDetail("alice", detail);
        verify(valueOperations).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldNotCacheProcessingResume() {
        cacheService.putDetail("alice", detail(ResumeStatus.PROCESSING));

        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldFailOpenWhenRedisIsUnavailable() {
        when(valueOperations.get(anyString()))
                .thenThrow(new RedisConnectionFailureException("redis unavailable"));

        assertThat(cacheService.getDetail("alice", 42L)).isEmpty();
    }

    private ResumeDetail detail(ResumeStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 7, 17, 12, 0);
        return new ResumeDetail(
                42L,
                "resume.pdf",
                "42.pdf",
                "Java Spring Boot",
                "{}",
                status,
                null,
                now,
                now
        );
    }
}
