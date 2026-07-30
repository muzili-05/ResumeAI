package com.resumeai.resume.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisBrowserImportTokenServiceTest {

    @Test
    void shouldStoreOnlyTokenDigestAndResolveTheOwner() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> operations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(operations);
        RedisBrowserImportTokenService service = new RedisBrowserImportTokenService(redisTemplate);

        var issued = service.issue("alice");
        when(operations.get(anyString())).thenReturn("alice");

        assertThat(issued.token()).hasSizeGreaterThan(30);
        assertThat(service.resolveUsername(issued.token())).contains("alice");
        verify(operations).set(anyString(), eq("alice"), eq(Duration.ofHours(8)));
    }
}
