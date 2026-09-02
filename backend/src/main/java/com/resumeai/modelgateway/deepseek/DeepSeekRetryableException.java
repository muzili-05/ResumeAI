package com.resumeai.modelgateway.deepseek;

/** 表示可通过重试或熔断保护处理的 DeepSeek 临时故障。 */
public class DeepSeekRetryableException extends RuntimeException {
    public DeepSeekRetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
