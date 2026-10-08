package com.resumeai.resume.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * ResumeProcessingProperties 绑定并校验对应的外部配置项。
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "resume.processing")
public class ResumeProcessingProperties {
    @Min(1)
    private int maxPages = 100;

    @Min(1000)
    private int maxExtractedChars = 200_000;

    @Min(1000)
    private int aiInputChars = 12_000;

    /**
     * 执行 isProcessingConfigurationValid 对应的业务操作。
     * @return 方法执行结果
     */
    @AssertTrue(message = "AI 输入上限不能超过简历文本上限")
    public boolean isProcessingConfigurationValid() {
        return aiInputChars <= maxExtractedChars;
    }
}
