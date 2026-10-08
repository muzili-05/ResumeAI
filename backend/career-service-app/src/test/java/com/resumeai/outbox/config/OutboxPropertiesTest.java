package com.resumeai.outbox.config;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxPropertiesTest {
    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void shouldRejectInitialBackoffAboveMaximum() {
        OutboxProperties properties = new OutboxProperties();
        properties.setInitialBackoffMs(2_000);
        properties.setMaxBackoffMs(1_000);

        assertThat(validator.validate(properties))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("backoffRangeValid");
    }
}
