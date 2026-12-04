package com.resumeai.modelgateway.deepseek;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DeepSeek 对话补全接口客户端。
 *
 * <p>负责构造 HTTP 请求、设置超时、提取模型返回内容和屏蔽外部接口异常。
 * 当 API Key 缺失或调用失败时返回空结果，由上层服务执行本地降级。</p>
 */
@Component
@Slf4j
public class DeepSeekClient {
    private final RestClient restClient;
    private final String apiKey;
    private final String model;

    /**
     * 创建 DeepSeek 客户端并配置连接与读取超时。
     *
     * @param baseUrl DeepSeek API 基础地址
     * @param apiKey API 访问密钥
     * @param model 使用的模型名称
     * @param timeoutSeconds 最大读取超时秒数
     */
    public DeepSeekClient(
            @Value("${deepseek.base-url:https://api.deepseek.com}") String baseUrl,
            @Value("${deepseek.api-key:}") String apiKey,
            @Value("${deepseek.model:deepseek-v4-flash}") String model,
            @Value("${deepseek.timeout-seconds:45}") int timeoutSeconds
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(Math.min(timeoutSeconds, 15)));
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.apiKey = apiKey;
        this.model = model;
    }

    /**
     * 在应用启动后记录 DeepSeek 是否已正确配置。
     *
     * <p>日志不会输出 API Key，避免敏感凭据泄漏。</p>
     */
    @PostConstruct
    void logConfigurationStatus() {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("未配置 API Key，DeepSeek 停用，改用本地演示：event=deepseek_disabled reason=api_key_missing fallback=LOCAL_DEMO");
            return;
        }
        log.info("DeepSeek 已配置：event=deepseek_configured model={}", model);
    }

    /**
     * 请求 DeepSeek 生成 JSON 对象格式的回答。
     *
     * @param systemPrompt 约束模型角色和输出结构的系统提示词
     * @param userPrompt 包含具体业务输入的用户提示词
     * @return 模型消息正文；未配置、超时、HTTP 错误或空响应时返回空
     */
    public Optional<String> chatJson(String systemPrompt, String userPrompt) {
        return chatJsonWithUsage(systemPrompt, userPrompt).map(DeepSeekChatResult::content);
    }

    /**
     * 请求 DeepSeek 生成 JSON 对象格式的回答，并保留 Provider 返回的 usage。
     *
     * @param systemPrompt 约束模型角色和输出结构的系统提示词
     * @param userPrompt 包含具体业务输入的用户提示词
     * @return 模型消息正文与可选 usage；未配置、超时、HTTP 错误或空响应时返回空
     */
    public Optional<DeepSeekChatResult> chatJsonWithUsage(String systemPrompt, String userPrompt) {
        return chatJsonWithUsage(systemPrompt, userPrompt, 1_200, 0.35d);
    }

    /**
     * 使用调用方声明的输出预算和温度请求模型，保证模型网关契约真正传递到 Provider。
     */
    @Retry(name = "deepseek")
    @CircuitBreaker(name = "deepseek")
    @Bulkhead(name = "deepseek", type = Bulkhead.Type.SEMAPHORE)
    public Optional<DeepSeekChatResult> chatJsonWithUsage(
            String systemPrompt,
            String userPrompt,
            int maxOutputTokens,
            double temperature
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> request = Map.of(
                    "model", model,
                    "temperature", temperature,
                    "max_tokens", maxOutputTokens,
                    "thinking", Map.of("type", "disabled"),
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)
                    )
            );
            JsonNode response = restClient.post()
                    .uri("/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                log.warn("DeepSeek 响应体为空：event=deepseek_empty_response model={} reason=response_body_missing", model);
                return Optional.empty();
            }
            String content = response.at("/choices/0/message/content").textValue();
            if (content == null || content.isBlank()) {
                log.warn("DeepSeek 返回内容为空：event=deepseek_empty_response model={} reason=message_content_missing", model);
                return Optional.empty();
            }
            return Optional.of(new DeepSeekChatResult(content, readProviderUsage(response)));
        } catch (RestClientResponseException exception) {
            log.warn(
                    "DeepSeek 请求失败，HTTP 错误：event=deepseek_request_failed model={} status={} reason=http_error",
                    model,
                    exception.getStatusCode().value()
            );
            if (exception.getStatusCode().is5xxServerError()
                    || exception.getStatusCode().value() == 429) {
                throw new DeepSeekRetryableException("DeepSeek temporary HTTP failure", exception);
            }
            return Optional.empty();
        } catch (Exception exception) {
            log.warn(
                    "DeepSeek 请求失败：event=deepseek_request_failed model={} reason={}",
                    model,
                    exception.getClass().getSimpleName()
            );
            throw new DeepSeekRetryableException("DeepSeek request failed", exception);
        }
    }

    private DeepSeekChatResult.ProviderUsage readProviderUsage(JsonNode response) {
        JsonNode usage = response.path("usage");
        if (usage.isMissingNode() || usage.isNull()) {
            return null;
        }
        JsonNode promptTokens = usage.get("prompt_tokens");
        JsonNode completionTokens = usage.get("completion_tokens");
        JsonNode totalTokens = usage.get("total_tokens");
        if (!isNonNegativeInteger(promptTokens)
                || !isNonNegativeInteger(completionTokens)
                || !isNonNegativeInteger(totalTokens)) {
            log.warn("忽略缺失或无效的 token 用量：event=deepseek_usage_ignored model={} reason=usage_fields_missing_or_invalid", model);
            return null;
        }
        try {
            return new DeepSeekChatResult.ProviderUsage(
                    promptTokens.intValue(),
                    completionTokens.intValue(),
                    totalTokens.intValue()
            );
        } catch (IllegalArgumentException exception) {
            log.warn("忽略无效的 token 用量：event=deepseek_usage_ignored model={} reason={}", model, exception.getMessage());
            return null;
        }
    }

    private boolean isNonNegativeInteger(JsonNode value) {
        return value != null && value.canConvertToInt() && value.intValue() >= 0;
    }
}
