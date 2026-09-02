package com.resumeai.modelgateway;

import com.resumeai.modelgateway.deepseek.DeepSeekClient;
import com.resumeai.modelgateway.deepseek.DeepSeekChatResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultModelGatewayTest {
    @Test
    void localDemoProviderShouldReturnEmptyWithoutCallingRemoteModel() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("local-demo");
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("请解析简历"));

        assertThat(result).isEmpty();
        verify(deepSeekClient, never()).chatJsonWithUsage(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                anyInt(),
                anyDouble()
        );
    }

    @Test
    void unknownProviderShouldFailClosedAndUseBusinessFallback() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("unknown-vendor");
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("请解析简历"));

        assertThat(result).isEmpty();
        verify(deepSeekClient, never()).chatJsonWithUsage(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                anyInt(),
                anyDouble()
        );
    }

    @Test
    void deepSeekProviderShouldTruncateUserPromptAndReturnModelMetadata() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        when(deepSeekClient.chatJsonWithUsage(
                eq("system"), org.mockito.ArgumentMatchers.anyString(), eq(1200), eq(0.35d)))
                .thenReturn(Optional.of(new DeepSeekChatResult("{\"source\":\"DEEPSEEK\"}", null)));
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("deepseek");
        properties.setModelName("deepseek-test");
        properties.setMaxPromptChars(500);
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("x".repeat(700)));

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(deepSeekClient).chatJsonWithUsage(
                eq("system"), userPromptCaptor.capture(), eq(1200), eq(0.35d));
        assertThat(userPromptCaptor.getValue()).hasSize(500);
        assertThat(result).hasValueSatisfying(value -> {
            assertThat(value.provider()).isEqualTo("deepseek");
            assertThat(value.modelName()).isEqualTo("deepseek-test");
            assertThat(value.content()).contains("DEEPSEEK");
            assertThat(value.latencyMs()).isZero();
            assertThat(value.usage().promptChars()).isEqualTo(506);
            assertThat(value.usage().completionChars()).isEqualTo("{\"source\":\"DEEPSEEK\"}".length());
            assertThat(value.usage().totalChars()).isEqualTo(506 + "{\"source\":\"DEEPSEEK\"}".length());
            assertThat(value.usage().providerPromptTokens()).isNull();
            assertThat(value.usage().estimatedCostMicros()).isNull();
            assertThat(value.usage().usageSource()).isEqualTo("CHAR_ESTIMATE");
        });
    }

    @Test
    void deepSeekProviderShouldRecordProviderUsageAndConfiguredCost() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        when(deepSeekClient.chatJsonWithUsage(
                eq("system"), org.mockito.ArgumentMatchers.anyString(), eq(1200), eq(0.35d)))
                .thenReturn(Optional.of(new DeepSeekChatResult(
                        "{\"source\":\"DEEPSEEK\"}",
                        new DeepSeekChatResult.ProviderUsage(700, 300, 1000)
                )));
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("deepseek");
        properties.setModelName("deepseek-test");
        properties.setInputTokenPriceMicrosPer1k(100);
        properties.setOutputTokenPriceMicrosPer1k(500);
        properties.setCostCurrency("USD");
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("请解析简历"));

        assertThat(result).hasValueSatisfying(value -> {
            assertThat(value.usage().usageSource()).isEqualTo("PROVIDER_USAGE");
            assertThat(value.usage().providerPromptTokens()).isEqualTo(700);
            assertThat(value.usage().providerCompletionTokens()).isEqualTo(300);
            assertThat(value.usage().providerTotalTokens()).isEqualTo(1000);
            assertThat(value.usage().estimatedCostMicros()).isEqualTo(220);
            assertThat(value.usage().costCurrency()).isEqualTo("USD");
        });
    }

    private DefaultModelGateway newGateway(DeepSeekClient deepSeekClient, ModelGatewayProperties properties) {
        return new DefaultModelGateway(
                deepSeekClient,
                properties,
                Clock.fixed(Instant.parse("2026-07-30T00:00:00Z"), ZoneOffset.UTC)
        );
    }

    private ModelGatewayProperties defaultProperties() {
        ModelGatewayProperties properties = new ModelGatewayProperties();
        properties.setProvider("deepseek");
        properties.setModelName("deepseek-v4-flash");
        properties.setMaxPromptChars(8000);
        return properties;
    }

    private ModelGatewayRequest request(String userPrompt) {
        return new ModelGatewayRequest("resume_parse", "system", userPrompt, 1200, 0.35);
    }
}
