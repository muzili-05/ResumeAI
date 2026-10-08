package com.resumeai.resume.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * ResumeCacheProperties 绑定并校验对应的外部配置项。
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "resume.cache")
public class ResumeCacheProperties {
    private boolean enabled = true;

    @NotBlank
    private String keyPrefix = "resumeai:cache";

    @NotBlank
    private String schemaVersion = "v2";

    @NotNull
    private Duration detailTtl = Duration.ofMinutes(10);

    @NotNull
    private Duration optimizationTtl = Duration.ofMinutes(30);

    @NotNull
    private Duration ttlJitter = Duration.ofMinutes(1);

    @Min(1024)
    private int maxValueBytes = 256 * 1024;

    /**
     * 执行 isDurationConfigurationValid 对应的业务操作。
     * @return 方法执行结果
     */
    @AssertTrue(message = "resume.cache TTL 必须大于 0，抖动不能为负数")
    public boolean isDurationConfigurationValid() {
        return !detailTtl.isZero()
                && !detailTtl.isNegative()
                && !optimizationTtl.isZero()
                && !optimizationTtl.isNegative()
                && !ttlJitter.isNegative();
    }
}
