package com.resumeai.aijob.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * AI 后台任务线程池、扫描和版本配置。
 */
@ConfigurationProperties(prefix = "ai.jobs")
@Validated
@Getter
@Setter
public class AiJobProperties {
    @Min(1)
    private int corePoolSize = 2;

    @Min(1)
    private int maxPoolSize = 4;

    @Min(1)
    private int queueCapacity = 50;

    @Min(1)
    private int dispatchBatchSize = 20;

    @Min(100)
    private long dispatchDelayMs = 2000;

    @Min(1000)
    private long staleAfterMs = 600000;

    @NotBlank
    private String promptVersion = "resume-optimize-v1";

    @NotBlank
    private String modelName = "deepseek-configured";

    @AssertTrue(message = "AI 任务最大线程数不能小于核心线程数")
    public boolean isPoolSizeValid() {
        return maxPoolSize >= corePoolSize;
    }
}
