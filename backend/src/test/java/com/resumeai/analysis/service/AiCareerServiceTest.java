package com.resumeai.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.service.impl.AiCareerServiceImpl;
import com.resumeai.modelgateway.ModelGateway;
import com.resumeai.modelgateway.ModelGatewayRequest;
import com.resumeai.modelgateway.ModelGatewayResult;
import com.resumeai.modelgateway.ModelGatewayUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiCareerServiceTest {
    private AiCareerService service;

    @BeforeEach
    void setUp() {
        ModelGateway modelGateway = mock(ModelGateway.class);
        when(modelGateway.chatJson(any(ModelGatewayRequest.class))).thenReturn(Optional.empty());
        service = new AiCareerServiceImpl(modelGateway, new ObjectMapper());
    }

    @Test
    void shouldParseResumeWithoutApiKey() {
        var profile = service.parseResume("Java 开发工程师\n负责 Spring Boot 微服务开发和 MySQL 优化，接口耗时降低 30%");

        assertThat(profile.source()).isEqualTo("LOCAL_DEMO");
        assertThat(profile.skills()).contains("Java", "Spring Boot", "MySQL", "微服务");
    }

    @Test
    void shouldOptimizeAgainstJobDescription() {
        var result = service.optimizeResume("Java Spring Boot MySQL 项目开发", "Java Spring Boot Redis Docker");

        assertThat(result.score()).isBetween(0, 100);
        assertThat(result.matchedSkills()).contains("Java", "Spring Boot");
        assertThat(result.missingSkills()).contains("Redis", "Docker");
    }

    @Test
    void shouldGenerateQuestionAndEvaluateAnswer() {
        var question = service.nextQuestion(new InterviewQuestionRequest(
                "Java Spring Boot 微服务项目", "Java 后端工程师", List.of()));
        var evaluation = service.evaluateAnswer(new InterviewEvaluationRequest(
                "Java Spring Boot 微服务项目", "Java 后端工程师", question.question(),
                "我负责服务拆分和接口优化，最终响应时间降低了 30%。", List.of()));

        assertThat(question.question()).isNotBlank();
        assertThat(evaluation.score()).isBetween(0, 100);
        assertThat(evaluation.improvements()).isNotEmpty();
    }

    @Test
    void shouldGiveZeroForInvalidAnswerWhenFallbackIsCalledDirectly() {
        var evaluation = service.evaluateAnswer(new InterviewEvaluationRequest(
                "Java Spring Boot 微服务项目",
                "Java 后端工程师",
                "请介绍项目经验",
                "？",
                List.of()
        ));

        assertThat(evaluation.score()).isZero();
        assertThat(evaluation.strengths()).isEmpty();
        assertThat(evaluation.feedback()).contains("无效");
        assertThat(evaluation.source()).isEqualTo("LOCAL_DEMO");
    }

    @Test
    void shouldTreatNullHistoryAsEmpty() {
        var question = service.nextQuestion(new InterviewQuestionRequest(
                "Java Spring Boot 微服务项目",
                "Java 后端工程师",
                null
        ));

        assertThat(question.question()).isNotBlank();
        assertThat(question.source()).isEqualTo("LOCAL_DEMO");
    }

    @Test
    void shouldNormalizeUntrustedModelOutput() {
        ModelGateway modelGateway = mock(ModelGateway.class);
        when(modelGateway.chatJson(any(ModelGatewayRequest.class))).thenReturn(Optional.of(new ModelGatewayResult(
                "deepseek",
                "deepseek-v4-flash",
                """
                {
                  "score": 135,
                  "matchedSkills": null,
                  "missingSkills": [" Redis ", null, ""],
                  "optimizedSummary": null,
                  "rewrittenHighlights": null,
                  "suggestions": [" 保留真实经历 "],
                  "source": "LOCAL_DEMO"
                }
                """,
                12,
                new ModelGatewayUsage(10, 20, 30)
        )));
        service = new AiCareerServiceImpl(modelGateway, new ObjectMapper());

        var result = service.optimizeResume("Java 项目", "Java Redis 后端岗位");

        assertThat(result.score()).isEqualTo(100);
        assertThat(result.matchedSkills()).containsExactly("Java");
        assertThat(result.missingSkills()).containsExactly("Redis");
        assertThat(result.suggestions()).containsExactly("保留真实经历");
        assertThat(result.optimizedSummary()).isNotBlank();
        assertThat(result.source()).isEqualTo("DEEPSEEK");
    }

    @Test
    void shouldFlattenObjectItemsReturnedByDeepSeekForResumeLists() {
        ModelGateway modelGateway = mock(ModelGateway.class);
        when(modelGateway.chatJson(any(ModelGatewayRequest.class))).thenReturn(Optional.of(new ModelGatewayResult(
                "deepseek",
                "deepseek-v4-flash",
                """
                {
                  "professionalSummary": "Java 后端开发实习生",
                  "skills": ["Java", {"framework": "Spring Boot"}],
                  "experiences": [{
                    "company": "示例科技",
                    "role": "后端开发实习生",
                    "achievement": "接口耗时降低 30%"
                  }],
                  "education": {"school": "示例大学", "degree": "本科"},
                  "highlights": ["熟悉 MySQL"],
                  "source": "DEEPSEEK"
                }
                """,
                9,
                new ModelGatewayUsage(10, 20, 30)
        )));
        service = new AiCareerServiceImpl(modelGateway, new ObjectMapper());

        var profile = service.parseResume("Java Spring Boot MySQL");

        assertThat(profile.source()).isEqualTo("DEEPSEEK");
        assertThat(profile.skills()).containsExactly("Java", "framework：Spring Boot", "MySQL");
        assertThat(profile.experiences()).containsExactly(
                "company：示例科技；role：后端开发实习生；achievement：接口耗时降低 30%");
        assertThat(profile.education()).containsExactly("school：示例大学；degree：本科");
    }
}
