package com.resumeai.analysis.model;

import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewTurnContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AiModelsValidationTest {
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATOR_FACTORY.getValidator();

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    @Test
    void shouldValidateNestedHistoryFields() {
        InterviewTurnContext invalidTurn = new InterviewTurnContext("", "", 101, "x".repeat(10001));
        InterviewQuestionRequest request = new InterviewQuestionRequest(
                "Java resume",
                "Java job",
                List.of(invalidTurn)
        );

        Set<ConstraintViolation<InterviewQuestionRequest>> violations = VALIDATOR.validate(request);

        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains(
                        "history[0].question",
                        "history[0].answer",
                        "history[0].score",
                        "history[0].feedback"
                );
    }

    @Test
    void shouldRejectOversizedHistory() {
        InterviewTurnContext validTurn = new InterviewTurnContext(
                "question",
                "answer",
                80,
                "feedback"
        );
        InterviewQuestionRequest request = new InterviewQuestionRequest(
                "Java resume",
                "Java job",
                Collections.nCopies(21, validTurn)
        );

        assertThat(VALIDATOR.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("history");
    }

    @Test
    void shouldRejectPunctuationOnlyInterviewAnswer() {
        InterviewEvaluationRequest request = new InterviewEvaluationRequest(
                "Java Spring Boot 项目经历",
                "Java 后端工程师岗位描述",
                "请介绍一个真实项目",
                "？！？",
                List.of()
        );

        assertThat(VALIDATOR.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("answer");
    }
}
