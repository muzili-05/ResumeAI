package com.resumeai.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class JwtSecurityContextTest {

    private static final String VALID_SECRET =
            "dGVzdC1vbmx5LWp3dC1zaWduaW5nLWtleS0zMi1ieXRlcy1sb25nIQ==";
    private static final String SHORT_SECRET = "dG9vLXNob3J0";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    ValidationAutoConfiguration.class
            ))
            .withUserConfiguration(JwtTestConfiguration.class);

    @Test
    void shouldStartWithValidJwtConfiguration() {
        contextRunner
                .withPropertyValues("security.jwt.secret=" + VALID_SECRET)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(JwtProperties.class);
                    assertThat(context).hasSingleBean(JwtSigningKeyProvider.class);
                });
    }

    @Test
    void shouldFailFastWhenSecretIsMissing() {
        contextRunner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasStackTraceContaining("security.jwt.secret");
        });
    }

    @Test
    void shouldFailFastWhenSecretIsEmpty() {
        contextRunner
                .withPropertyValues("security.jwt.secret=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("security.jwt.secret");
                });
    }

    @Test
    void shouldFailFastWhenSecretIsNotStandardBase64() {
        contextRunner
                .withPropertyValues("security.jwt.secret=not_standard_base64")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("must be standard Base64");
                });
    }

    @Test
    void shouldFailFastWhenDecodedSecretIsTooShort() {
        contextRunner
                .withPropertyValues("security.jwt.secret=" + SHORT_SECRET)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("must decode to at least 32 bytes");
                });
    }

    @Test
    void shouldFailFastWhenExpirationIsNotPositive() {
        contextRunner
                .withPropertyValues(
                        "security.jwt.secret=" + VALID_SECRET,
                        "security.jwt.expiration-ms=0"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("security.jwt.expiration-ms");
                });
    }

    @Test
    void shouldFailFastWhenExpirationExceedsSevenDays() {
        contextRunner
                .withPropertyValues(
                        "security.jwt.secret=" + VALID_SECRET,
                        "security.jwt.expiration-ms=" + Long.MAX_VALUE
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("不能超过 7 天");
                });
    }

    @Test
    void shouldFailFastWhenIssuerOrAudienceIsBlank() {
        contextRunner
                .withPropertyValues(
                        "security.jwt.secret=" + VALID_SECRET,
                        "security.jwt.issuer="
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("security.jwt.issuer");
                });

        contextRunner
                .withPropertyValues(
                        "security.jwt.secret=" + VALID_SECRET,
                        "security.jwt.audience="
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("security.jwt.audience");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(JwtProperties.class)
    @Import(JwtSigningKeyProvider.class)
    static class JwtTestConfiguration {
    }
}
