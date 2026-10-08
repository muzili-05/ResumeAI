package com.resumeai.modelgateway;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelGatewayUsageTest {
    @Test
    void charEstimateShouldNotPretendToHaveProviderTokens() {
        ModelGatewayUsage usage = new ModelGatewayUsage(10, 5, 15);

        assertThat(usage.usageSource()).isEqualTo("CHAR_ESTIMATE");
        assertThat(usage.providerPromptTokens()).isNull();
        assertThat(usage.estimatedCostMicros()).isNull();
    }

    @Test
    void providerUsageMustBeComplete() {
        assertThatThrownBy(() -> new ModelGatewayUsage(
                10,
                5,
                15,
                7,
                null,
                10,
                100L,
                "USD",
                "PROVIDER_USAGE"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("complete");
    }

    @Test
    void providerUsageMustUseProviderSource() {
        assertThatThrownBy(() -> new ModelGatewayUsage(
                10,
                5,
                15,
                7,
                3,
                10,
                100L,
                "USD",
                "CHAR_ESTIMATE"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PROVIDER_USAGE");
    }
}
