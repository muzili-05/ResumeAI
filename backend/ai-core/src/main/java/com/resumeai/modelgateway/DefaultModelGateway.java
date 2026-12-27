package com.resumeai.modelgateway;

import com.resumeai.guardrail.PiiMasker;
import com.resumeai.modelgateway.agy.AgyClient;
import com.resumeai.modelgateway.deepseek.DeepSeekClient;
import com.resumeai.modelgateway.deepseek.DeepSeekChatResult;
import com.resumeai.observability.ResumeAiMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;

/**
 * 默认模型网关实现。
 *
 * <p>A6.1 只接入现有 DeepSeek HTTP 客户端，并提供 local-demo 显式降级开关。
 * 后续 OpenAI、DeepSeek 新模型或私有模型都应该扩展这个网关，而不是让业务层直接调用。</p>
 */
@Component
@Slf4j
public class DefaultModelGateway implements ModelGateway {
    private final DeepSeekClient deepSeekClient;
    private final AgyClient agyClient;
    private final ModelGatewayProperties properties;
    private final Clock modelGatewayClock;
    private final ResumeAiMetrics metrics;

    public DefaultModelGateway(
            DeepSeekClient deepSeekClient,
            AgyClient agyClient,
            ModelGatewayProperties properties,
            Clock modelGatewayClock
    ) {
        this(deepSeekClient, agyClient, properties, modelGatewayClock, null);
    }

    // Spring 必须使用带指标的构造器，否则模型调用与降级指标不会被记录。
    @Autowired
    public DefaultModelGateway(
            DeepSeekClient deepSeekClient,
            AgyClient agyClient,
            ModelGatewayProperties properties,
            Clock modelGatewayClock,
            ResumeAiMetrics metrics
    ) {
        this.deepSeekClient = deepSeekClient;
        this.agyClient = agyClient;
        this.properties = properties;
        this.modelGatewayClock = modelGatewayClock;
        this.metrics = metrics;
    }

    @Override
    public Optional<ModelGatewayResult> chatJson(ModelGatewayRequest request) {
        if (!properties.isEnabled()) {
            recordFallback(request, "disabled", 0);
            log.info("模型网关未启用：event=model_gateway_disabled useCase={}", request.useCase());
            return Optional.empty();
        }
        String provider = properties.getProvider().trim().toLowerCase(Locale.ROOT);
        if ("local-demo".equals(provider)) {
            recordFallback(request, "local_demo", 0);
            log.info("使用本地演示模型：event=model_gateway_local_demo useCase={} model={}", request.useCase(), properties.getModelName());
            return Optional.empty();
        }
        if (!"deepseek".equals(provider) && !"agy".equals(provider)) {
            recordFallback(request, "unknown_provider", 0);
            log.warn("未知的模型提供方：event=model_gateway_unknown_provider provider={} useCase={}", provider, request.useCase());
            return Optional.empty();
        }
        // 发送到外部模型前脱敏个人信息；只记录类型与数量，不记录原文。
        PiiMasker.Result masked = PiiMasker.mask(request.userPrompt());
        recordMasking(request.useCase(), masked);
        String userPrompt = truncate(masked.text(), properties.getMaxPromptChars());
        int promptChars = request.systemPrompt().length() + userPrompt.length();
        long startedAt = modelGatewayClock.millis();
        Optional<DeepSeekChatResult> response;
        try {
            response = "agy".equals(provider)
                    ? Optional.of(agyClient.chatJson(properties.getModelName(), request.systemPrompt(), userPrompt))
                    : deepSeekClient.chatJsonWithUsage(
                            request.systemPrompt(),
                            userPrompt,
                            request.maxOutputTokens(),
                            request.temperature()
                    );
        } catch (RuntimeException exception) {
            // 外部模型保护组件失败时，继续走业务层的 LOCAL_DEMO/规则降级。
            log.warn("模型提供方调用失败：event=model_gateway_provider_failure provider={} useCase={} reason={}",
                    provider, request.useCase(), exception.getClass().getSimpleName());
            recordFallback(request, "provider_failure", latencyMs(modelGatewayClock, startedAt));
            response = Optional.empty();
        }
        long latencyMs = Math.max(0, modelGatewayClock.millis() - startedAt);
        response.ifPresentOrElse(
                ignored -> {
                    if (metrics != null) metrics.modelCall(provider, request.useCase(), "success", latencyMs);
                    log.info(
                        "模型调用成功：event=model_gateway_call_succeeded provider={} model={} useCase={} latencyMs={}",
                        provider,
                        properties.getModelName(),
                        request.useCase(),
                        latencyMs
                    );
                },
                () -> {
                    recordFallback(request, "empty_response", latencyMs);
                    log.warn(
                    "模型返回为空：event=model_gateway_call_empty provider={} model={} useCase={} latencyMs={}",
                        provider,
                        properties.getModelName(),
                        request.useCase(),
                        latencyMs
                    );
                }
        );
        return response.map(value -> new ModelGatewayResult(
                provider,
                properties.getModelName(),
                value.content(),
                latencyMs,
                usage(promptChars, value)
        ));
    }

    private void recordFallback(ModelGatewayRequest request, String reason, long latencyMs) {
        if (metrics != null) {
            metrics.modelCall(properties.getProvider(), request.useCase(), "fallback", latencyMs);
            metrics.aiFallback(request.useCase(), reason);
        }
    }

    private long latencyMs(Clock clock, long startedAt) {
        return Math.max(0, clock.millis() - startedAt);
    }

    private ModelGatewayUsage usage(int promptChars, DeepSeekChatResult result) {
        int completionChars = result.content().length();
        int totalChars = promptChars + completionChars;
        DeepSeekChatResult.ProviderUsage providerUsage = result.usage();
        if (providerUsage == null) {
            return new ModelGatewayUsage(promptChars, completionChars, totalChars);
        }
        long estimatedCostMicros = estimateCostMicros(providerUsage);
        return new ModelGatewayUsage(
                promptChars,
                completionChars,
                totalChars,
                providerUsage.promptTokens(),
                providerUsage.completionTokens(),
                providerUsage.totalTokens(),
                estimatedCostMicros,
                properties.getCostCurrency(),
                "PROVIDER_USAGE"
        );
    }

    private long estimateCostMicros(DeepSeekChatResult.ProviderUsage providerUsage) {
        double inputCost = providerUsage.promptTokens() * properties.getInputTokenPriceMicrosPer1k() / 1000.0d;
        double outputCost = providerUsage.completionTokens() * properties.getOutputTokenPriceMicrosPer1k() / 1000.0d;
        return Math.round(inputCost + outputCost);
    }

    private String truncate(String value, int maxChars) {
        if (value.length() <= maxChars) {
            return value;
        }
        log.warn(
                "提示词过长，已截断：event=model_gateway_prompt_truncated originalChars={} retainedChars={}",
                value.length(),
                maxChars
        );
        return value.substring(0, maxChars);
    }

    private void recordMasking(String useCase, PiiMasker.Result masked) {
        if (masked.total() == 0) return;
        log.info("已脱敏个人信息：event=pii_masked useCase={} counts={}", useCase, masked.counts());
        if (metrics != null) masked.counts().forEach((type, count) -> metrics.piiMasked(useCase, type, count));
    }
}
