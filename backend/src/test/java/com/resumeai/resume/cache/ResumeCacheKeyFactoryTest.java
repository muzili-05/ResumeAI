package com.resumeai.resume.cache;

import com.resumeai.resume.config.ResumeCacheProperties;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ResumeCacheKeyFactoryTest {
    private final ResumeCacheKeyFactory factory = new ResumeCacheKeyFactory(properties());

    @Test
    void shouldIsolateUsersAndHideSensitiveTextInKeys() {
        String alice = factory.optimizationKey(
                "alice",
                42L,
                LocalDateTime.of(2026, 7, 17, 12, 0),
                "Java  Spring Boot\nRedis"
        );
        String bob = factory.optimizationKey(
                "bob",
                42L,
                LocalDateTime.of(2026, 7, 17, 12, 0),
                "Java Spring Boot Redis"
        );

        assertThat(alice)
                .startsWith("resumeai:cache:v1:optimization:")
                .doesNotContain("alice", "Java", "Redis", "Bearer");
        assertThat(bob).isNotEqualTo(alice);
    }

    @Test
    void shouldTreatWhitespaceOnlyJobDescriptionDifferencesAsTheSameRequest() {
        LocalDateTime updatedAt = LocalDateTime.of(2026, 7, 17, 12, 0);

        assertThat(factory.optimizationKey("alice", 1L, updatedAt, "Java  Redis"))
                .isEqualTo(factory.optimizationKey("alice", 1L, updatedAt, " Java\nRedis "));
    }

    private ResumeCacheProperties properties() {
        ResumeCacheProperties properties = new ResumeCacheProperties();
        properties.setKeyPrefix("resumeai:cache");
        properties.setSchemaVersion("v1");
        return properties;
    }
}
