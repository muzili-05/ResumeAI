package com.resumeai.agent.config;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class AgentDispatchPropertiesTest {
    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();
    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void shouldProvideSafeBackwardCompatibleDefaults() {
        AgentDispatchProperties properties = new AgentDispatchProperties();

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(properties.getMode())
                .isEqualTo(AgentDispatchProperties.Mode.LOCAL);
        assertThat(properties.getExchange()).isEqualTo("career.agent.exchange");
        assertThat(properties.getQueue()).isEqualTo("career.agent.run.queue");
        assertThat(properties.isConsumerEnabled()).isFalse();
        assertThat(properties.getConsumerMaxAttempts()).isEqualTo(30);
        assertThat(properties.getConsumerShutdownTimeoutMs())
                .isEqualTo(30_000);
        assertThat(properties.getPublisherConfirmTimeoutMs()).isEqualTo(3_000);
    }

    @Test
    void shouldBindOutboxModeAndFailFastForInvalidConfirmTimeout() {
        contextRunner
                .withPropertyValues(
                        "career.agent.dispatch.mode=OUTBOX",
                        "career.agent.dispatch.publisher-confirm-timeout-ms=5000"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AgentDispatchProperties properties =
                            context.getBean(AgentDispatchProperties.class);
                    assertThat(properties.getMode())
                            .isEqualTo(AgentDispatchProperties.Mode.OUTBOX);
                    assertThat(properties.getPublisherConfirmTimeoutMs())
                            .isEqualTo(5_000);
                });

        contextRunner
                .withPropertyValues(
                        "career.agent.dispatch.publisher-confirm-timeout-ms=99"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void shouldRejectBlankTopologyNames() {
        AgentDispatchProperties properties = new AgentDispatchProperties();
        properties.setQueue(" ");
        properties.setDeadLetterExchange("");

        assertThat(violations(properties))
                .containsExactlyInAnyOrder("queue", "deadLetterExchange");
    }

    private Set<String> violations(AgentDispatchProperties properties) {
        return validator.validate(properties).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AgentDispatchProperties.class)
    static class PropertiesConfiguration {
    }
}
