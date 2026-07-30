package com.resumeai.modelgateway;

import com.resumeai.analysis.client.DeepSeekClient;
import com.resumeai.analysis.client.DeepSeekChatResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@RequiredArgsConstructor
@Slf4j
public class DefaultModelGateway implements ModelGateway {
    private final DeepSeekClient deepSeekClient;
    private final ModelGatewayProperties properties;
    private final Clock modelGatewayClock;

    @Override
    public Optional<ModelGatewayResult> chatJson(ModelGatewayRequest request) {
        if (!properties.isEnabled()) {
            log.info("event=model_gateway_disabled useCase={}", request.useCase());
            return Optional.empty();
        }
        String provider = properties.getProvider().trim().toLowerCase(Locale.ROOT);
        if ("local-demo".equals(provider)) {
            log.info("event=model_gateway_local_demo useCase={} model={}", request.useCase(), properties.getModelName());
            return Optional.empty();
        }
        if (!"deepseek".equals(provider)) {
            log.warn("event=model_gateway_unknown_provider provider={} useCase={}", provider, request.useCase());
            return Optional.empty();
        }
        String userPrompt = truncate(request.userPrompt(), properties.getMaxPromptChars());
        int promptChars = request.systemPrompt().length() + userPrompt.length();
        long startedAt = modelGatewayClock.millis();
        Optional<DeepSeekChatResult> response = deepSeekClient.chatJsonWithUsage(request.systemPrompt(), userPrompt);
        long latencyMs = Math.max(0, modelGatewayClock.millis() - startedAt);
        response.ifPresentOrElse(
                ignored -> log.info(
                        "event=model_gateway_call_succeeded provider={} model={} useCase={} latencyMs={}",
                        provider,
                        properties.getModelName(),
                        request.useCase(),
                        latencyMs
                ),
                () -> log.warn(
                        "event=model_gateway_call_empty provider={} model={} useCase={} latencyMs={}",
                        provider,
                        properties.getModelName(),
                        request.useCase(),
                        latencyMs
                )
        );
        return response.map(value -> new ModelGatewayResult(
                provider,
                properties.getModelName(),
                value.content(),
                latencyMs,
                usage(promptChars, value)
        ));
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
        return value.substring(0, maxChars);
    }
}
