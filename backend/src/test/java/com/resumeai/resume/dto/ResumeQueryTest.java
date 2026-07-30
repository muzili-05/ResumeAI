package com.resumeai.resume.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ResumeQueryTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        validatorFactory.close();
    }

    @Test
    void shouldUseSafePaginationDefaults() {
        ResumeQuery query = new ResumeQuery();

        assertThat(query.getPage()).isEqualTo(1);
        assertThat(query.getSize()).isEqualTo(10);
        assertThat(validator.validate(query)).isEmpty();
    }

    @Test
    void shouldRejectPageBelowOneAndSizeAboveLimit() {
        ResumeQuery query = new ResumeQuery();
        query.setPage(0);
        query.setSize(51);

        Set<ConstraintViolation<ResumeQuery>> violations = validator.validate(query);

        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder("page", "size");
        assertThat(violations)
                .extracting(ConstraintViolation::getMessage)
                .contains("页码必须从 1 开始", "每页数量不能超过 50");
    }
}
