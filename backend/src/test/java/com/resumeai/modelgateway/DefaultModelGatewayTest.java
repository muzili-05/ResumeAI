package com.resumeai.modelgateway;

import com.resumeai.analysis.client.DeepSeekClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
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
        verify(deepSeekClient, never()).chatJson(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void unknownProviderShouldFailClosedAndUseBusinessFallback() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("unknown-vendor");
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("请解析简历"));

        assertThat(result).isEmpty();
        verify(deepSeekClient, never()).chatJson(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void deepSeekProviderShouldTruncateUserPromptAndReturnModelMetadata() {
        DeepSeekClient deepSeekClient = mock(DeepSeekClient.class);
        when(deepSeekClient.chatJson(eq("system"), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of("{\"source\":\"DEEPSEEK\"}"));
        ModelGatewayProperties properties = defaultProperties();
        properties.setProvider("deepseek");
        properties.setModelName("deepseek-test");
        properties.setMaxPromptChars(500);
        DefaultModelGateway gateway = newGateway(deepSeekClient, properties);

        Optional<ModelGatewayResult> result = gateway.chatJson(request("x".repeat(700)));

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(deepSeekClient).chatJson(eq("system"), userPromptCaptor.capture());
        assertThat(userPromptCaptor.getValue()).hasSize(500);
        assertThat(result).hasValueSatisfying(value -> {
            assertThat(value.provider()).isEqualTo("deepseek");
            assertThat(value.modelName()).isEqualTo("deepseek-test");
            assertThat(value.content()).contains("DEEPSEEK");
            assertThat(value.latencyMs()).isZero();
            assertThat(value.usage().promptChars()).isEqualTo(506);
            assertThat(value.usage().completionChars()).isEqualTo("{\"source\":\"DEEPSEEK\"}".length());
            assertThat(value.usage().totalChars()).isEqualTo(506 + "{\"source\":\"DEEPSEEK\"}".length());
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
