package com.resumeai.agent.config;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Career Agent 运行参数的边界校验。 */
class AgentRuntimePropertiesTest {
    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void shouldProvideValidAndOperationalDefaults() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(properties.isEnabled()).isTrue();
        assertThat(properties.getWorkflowVersion()).isEqualTo("career-fact-human-v4");
        assertThat(properties.getPlannerVersion()).isEqualTo("controlled-planner-v1");
        assertThat(properties.getPolicyVersion()).isEqualTo("controlled-policy-v1");
        assertThat(properties.getStaleAfterMs()).isEqualTo(600_000);
        assertThat(properties.getMaxSteps()).isEqualTo(8);
        assertThat(properties.getMaxToolCalls()).isEqualTo(8);
        assertThat(properties.getMaxModelCalls()).isEqualTo(2);
        assertThat(properties.getRunTimeoutMs()).isEqualTo(600_000);
        assertThat(properties.getStepTimeoutMs()).isEqualTo(45_000);
        assertThat(properties.getStepMaxAttempts()).isEqualTo(2);
    }

    @Test
    void shouldAcceptTheMinimumRecoveryAndWorkflowBoundaries() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setStaleAfterMs(1_000);
        properties.setMaxSteps(2);
        properties.setMaxToolCalls(0);
        properties.setMaxModelCalls(0);

        assertThat(validator.validate(properties)).isEmpty();
    }

    @Test
    void shouldUseV4ByDefaultAndKeepV3AsAControlledHistoricalWorkflow() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(AgentRuntimeProperties.isControlledWorkflowVersion(
                properties.getWorkflowVersion()
        )).isTrue();
        assertThat(new AgentRuntimeProperties().getWorkflowVersion())
                .isEqualTo(AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION);
        assertThat(AgentRuntimeProperties.isControlledWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        )).isTrue();
    }

    @Test
    void shouldRejectBlankWorkflowVersion() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(" ");

        assertThat(violatedProperties(properties)).containsExactly("workflowVersion");
    }

    @Test
    void shouldRejectStaleTimeoutBelowOneSecond() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setStaleAfterMs(999);

        assertThat(violatedProperties(properties)).containsExactly("staleAfterMs");
    }

    @Test
    void shouldRejectCapacityBelowTheTwoControlSteps() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setMaxSteps(1);

        assertThat(violatedProperties(properties)).containsExactly("maxSteps");
    }

    @Test
    void shouldBindCareerAgentConfigurationUsingTheDocumentedPrefix() {
        contextRunner
                .withPropertyValues(
                        "career.agent.workflow-version=career-evidence-v2",
                        "career.agent.enabled=false",
                        "career.agent.stale-after-ms=1500",
                        "career.agent.max-steps=9",
                        "career.agent.max-tool-calls=7",
                        "career.agent.max-model-calls=1"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AgentRuntimeProperties properties =
                            context.getBean(AgentRuntimeProperties.class);
                    assertThat(properties.isEnabled()).isFalse();
                    assertThat(properties.getWorkflowVersion())
                            .isEqualTo("career-evidence-v2");
                    assertThat(properties.getStaleAfterMs()).isEqualTo(1_500);
                    assertThat(properties.getMaxSteps()).isEqualTo(9);
                    assertThat(properties.getMaxToolCalls()).isEqualTo(7);
                    assertThat(properties.getMaxModelCalls()).isEqualTo(1);
                });
    }

    @Test
    void shouldFailFastWhenBoundConfigurationCannotHostControlSteps() {
        contextRunner
                .withPropertyValues("career.agent.max-steps=1")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void shouldFailFastWhenTimeoutsExceedTheTraceContract() {
        contextRunner
                .withPropertyValues("career.agent.run-timeout-ms=86400001")
                .run(context -> assertThat(context).hasFailed());
        contextRunner
                .withPropertyValues("career.agent.step-timeout-ms=300001")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void shouldFailFastWhenLegacyA1WorkflowVersionIsConfigured() {
        contextRunner
                .withPropertyValues(
                        "career.agent.workflow-version=career-fixed-v1"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void shouldRejectPlannerOrPolicyVersionsUnknownToTheTraceClient() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setPlannerVersion("controlled-planner-v2");
        properties.setPolicyVersion("controlled-policy-v2");

        assertThat(violatedProperties(properties))
                .containsExactlyInAnyOrder(
                        "plannerVersion",
                        "policyVersion"
                );
    }

    private Set<String> violatedProperties(AgentRuntimeProperties properties) {
        return validator.validate(properties).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.toSet());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AgentRuntimeProperties.class)
    static class PropertiesConfiguration {
    }
}
