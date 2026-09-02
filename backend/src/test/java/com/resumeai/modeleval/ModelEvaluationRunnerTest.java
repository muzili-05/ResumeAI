package com.resumeai.modeleval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.analysis.service.impl.AiCareerServiceImpl;
import com.resumeai.modelgateway.ModelGateway;
import com.resumeai.modelgateway.ModelGatewayRequest;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ModelEvaluationRunnerTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void shouldRunFixedEvaluationDatasetWithDeterministicLocalBaseline() throws Exception {
        ModelEvaluationDataset dataset = loadDataset();
        ModelGateway modelGateway = mock(ModelGateway.class);
        when(modelGateway.chatJson(any(ModelGatewayRequest.class))).thenReturn(Optional.empty());
        var aiCareerService = new AiCareerServiceImpl(modelGateway, OBJECT_MAPPER);
        var runner = new ModelEvaluationRunner(
                aiCareerService,
                Clock.fixed(Instant.parse("2026-07-30T00:00:00Z"), ZoneOffset.UTC)
        );

        ModelEvaluationReport report = runner.run(dataset);

        assertThat(report.datasetVersion()).isEqualTo("career-agent-a6-fixed-eval-v1");
        assertThat(report.modelProvider()).isEqualTo("local-demo");
        assertThat(report.totalCases()).isEqualTo(4);
        assertThat(report.passedCases())
                .as("评测详情: %s", report.results())
                .isEqualTo(4);
        assertThat(report.passed()).isTrue();
        assertThat(report.results())
                .allSatisfy(result -> assertThat(result.failures()).isEmpty());
    }

    @Test
    void shouldExposeFailureReasonWhenExpectedSkillIsMissing() throws Exception {
        ModelEvaluationDataset dataset = loadDataset();
        ModelEvaluationCase broken = new ModelEvaluationCase(
                "broken-skill-case",
                ModelEvaluationType.RESUME_PARSE,
                "只写了 Java，没有写容器编排经验。",
                null,
                null,
                null,
                java.util.List.of("Kubernetes"),
                java.util.List.of(),
                java.util.List.of(),
                0,
                "LOCAL_DEMO"
        );
        ModelEvaluationDataset brokenDataset = new ModelEvaluationDataset(
                dataset.datasetVersion(),
                dataset.modelProvider(),
                dataset.modelName(),
                java.util.List.of(broken)
        );
        ModelGateway modelGateway = mock(ModelGateway.class);
        when(modelGateway.chatJson(any(ModelGatewayRequest.class))).thenReturn(Optional.empty());
        var aiCareerService = new AiCareerServiceImpl(modelGateway, OBJECT_MAPPER);
        var runner = new ModelEvaluationRunner(aiCareerService, Clock.systemUTC());

        ModelEvaluationReport report = runner.run(brokenDataset);

        assertThat(report.passed()).isFalse();
        assertThat(report.results().get(0).failures()).anySatisfy(reason ->
                assertThat(reason).contains("skills missing"));
    }

    private ModelEvaluationDataset loadDataset() throws Exception {
        try (InputStream input = getClass().getResourceAsStream("/model-evaluation/a6-fixed-evaluation-v1.json")) {
            assertThat(input).isNotNull();
            return OBJECT_MAPPER.readValue(input, ModelEvaluationDataset.class);
        }
    }
}
