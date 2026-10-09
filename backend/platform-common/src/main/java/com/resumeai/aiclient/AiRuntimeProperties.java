package com.resumeai.aiclient;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 业务服务调用 AI 服务的内部地址、共享令牌和截止时间；AI 服务只使用其中的共享令牌。
 *
 * <p>两个服务都必须配置至少 32 位的共享令牌，否则启动失败，避免内部接口在缺少凭据时对外开放。</p>
 */
@ConfigurationProperties(prefix = "ai.runtime")
@Validated
public class AiRuntimeProperties {
    @NotBlank private String baseUrl = "http://localhost:8081";
    private String internalToken = "";
    @Min(100) private int connectTimeoutMs = 1000;
    @Min(1000) private int requestTimeoutMs = 55000;
    /** 知识检索只做向量查询，单独使用更短的读取超时。 */
    @Min(100) private int searchTimeoutMs = 5000;
    /** 业务服务同时调用 AI 服务的上限；AI 变慢时最多占用这么多业务线程。 */
    @Min(1) private int maxConcurrentCalls = 16;
    /** 等待调用名额的最长时间，超时即返回 AI_SERVICE_BUSY。 */
    @Min(0) private int acquireTimeoutMs = 200;

    @AssertTrue(message = "ai.runtime.internal-token (AI_INTERNAL_TOKEN) must contain at least 32 characters")
    public boolean isInternalTokenValid() {
        return internalToken != null && internalToken.length() >= 32;
    }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getInternalToken() { return internalToken; }
    public void setInternalToken(String internalToken) { this.internalToken = internalToken; }
    public int getConnectTimeoutMs() { return connectTimeoutMs; }
    public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
    public int getRequestTimeoutMs() { return requestTimeoutMs; }
    public void setRequestTimeoutMs(int requestTimeoutMs) { this.requestTimeoutMs = requestTimeoutMs; }
    public int getSearchTimeoutMs() { return searchTimeoutMs; }
    public void setSearchTimeoutMs(int searchTimeoutMs) { this.searchTimeoutMs = searchTimeoutMs; }
    public int getMaxConcurrentCalls() { return maxConcurrentCalls; }
    public void setMaxConcurrentCalls(int maxConcurrentCalls) { this.maxConcurrentCalls = maxConcurrentCalls; }
    public int getAcquireTimeoutMs() { return acquireTimeoutMs; }
    public void setAcquireTimeoutMs(int acquireTimeoutMs) { this.acquireTimeoutMs = acquireTimeoutMs; }
}
