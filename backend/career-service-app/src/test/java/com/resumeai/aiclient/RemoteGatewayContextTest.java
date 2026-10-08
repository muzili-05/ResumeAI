package com.resumeai.aiclient;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteGatewayContextTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(RemoteGatewayConfiguration.class)
            .withPropertyValues("ai.runtime.base-url=http://127.0.0.1:8081");

    @Test
    void springSelectsProductionConstructor() {
        runner.withPropertyValues("ai.runtime.internal-token=01234567890123456789012345678901").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RemoteCareerAiGateway.class);
            assertThat(context).hasSingleBean(CareerAiGateway.class);
        });
    }

    @Test
    void refusesToStartWithoutInternalToken() {
        runner.run(context -> assertThat(context).hasFailed()
                .getFailure().hasStackTraceContaining("ai.runtime.internal-token"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiRuntimeProperties.class)
    @Import(RemoteCareerAiGateway.class)
    static class RemoteGatewayConfiguration { }
}
