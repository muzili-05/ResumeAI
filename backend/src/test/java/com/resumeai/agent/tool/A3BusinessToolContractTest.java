package com.resumeai.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.tool.impl.ReportAssemblerTool;
import com.resumeai.agent.tool.impl.ResumeDraftGeneratorTool;
import com.resumeai.agent.tool.impl.StructureFactCheckerTool;
import com.resumeai.agent.tool.model.ReportAssemblyModels;
import com.resumeai.agent.tool.model.ResumeDraftModels;
import com.resumeai.agent.tool.model.StructureFactCheckModels;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.resume.service.ResumeAnalysisService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class A3BusinessToolContractTest {
    private static final ValidatorFactory VALIDATOR_FACTORY =
            Validation.buildDefaultValidatorFactory();
    private static final Validator BEAN_VALIDATOR =
            VALIDATOR_FACTORY.getValidator();
    private static final String RESUME_VERSION = "rv_" + "a".repeat(64);
    private static final String JD_VERSION = "jdv_" + "b".repeat(64);
    private static final AgentToolContext CONTEXT =
            new AgentToolContext(11L, 12L, "alice", 13L);

    private ObjectMapper objectMapper;
    private AgentToolRunner runner;
    private ResumeAnalysisService analysisService;
    private ResumeDraftGeneratorTool draftTool;
    private StructureFactCheckerTool factCheckTool;
    private ReportAssemblerTool reportTool;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        runner = new AgentToolRunner(
                BEAN_VALIDATOR,
                new AgentJsonSchemaValidator(objectMapper),
                new AgentArtifactCodec(objectMapper)
        );
        analysisService = mock(ResumeAnalysisService.class);
        draftTool = new ResumeDraftGeneratorTool(analysisService);
        factCheckTool = new StructureFactCheckerTool();
        reportTool = new ReportAssemblerTool();
    }

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    @Test
    void shouldRunModelBackedDraftThroughStrongContract() {
        when(analysisService.optimize(13L, "Java 后端岗位", "alice"))
                .thenReturn(new AnalysisModels.ResumeOptimization(
                        75,
                        List.of("Java"),
                        List.of("Kafka"),
                        "Java 后端候选人",
                        List.of("使用 Redis 解决缓存问题"),
                        List.of("补充真实量化结果"),
                        "LOCAL_DEMO"
                ));
        ResumeDraftModels.Input input = new ResumeDraftModels.Input(
                13L,
                "Java 后端岗位",
                101L,
                RESUME_VERSION,
                JD_VERSION,
                75
        );

        ToolArtifactEnvelope<ResumeDraftModels.Draft> envelope = runner.run(
                draftTool,
                CONTEXT,
                input,
                List.of(101L),
                RESUME_VERSION,
                JD_VERSION
        );

        assertThat(envelope.toolName()).isEqualTo("resume-draft-generator");
        assertThat(envelope.inputSchema())
                .isEqualTo("career-agent.rewrite-draft-input");
        assertThat(envelope.outputSchema())
                .isEqualTo("career-agent.rewrite-draft");
        assertThat(envelope.data().evidenceScore()).isEqualTo(75);
        assertThat(envelope.data().optimizedSummary())
                .isEqualTo("Java 后端候选人");
        verify(analysisService).optimize(13L, "Java 后端岗位", "alice");
    }

    @Test
    void draftToolMustRejectResumeOutsideToolContext() {
        ResumeDraftModels.Input input = new ResumeDraftModels.Input(
                99L,
                "Java 后端岗位",
                101L,
                RESUME_VERSION,
                JD_VERSION,
                75
        );

        assertThatThrownBy(() -> draftTool.execute(CONTEXT, input))
                .isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void shouldRunDeterministicStructureCheckThroughStrongContract() {
        ResumeDraftModels.Draft draft = draft(75);
        StructureFactCheckModels.Input input =
                new StructureFactCheckModels.Input(101L, 102L, 75, draft);

        ToolArtifactEnvelope<StructureFactCheckModels.Report> envelope =
                runner.run(
                        factCheckTool,
                        CONTEXT,
                        input,
                        List.of(101L, 102L),
                        RESUME_VERSION,
                        JD_VERSION
                );

        assertThat(envelope.toolName()).isEqualTo("structure-fact-checker");
        assertThat(envelope.outputSchema())
                .isEqualTo("career-agent.fact-check-report");
        assertThat(envelope.data().passed()).isTrue();
        assertThat(envelope.data().scopeNote()).contains("A4");
    }

    @Test
    void structureCheckMustRejectScoreMismatch() {
        StructureFactCheckModels.Input input =
                new StructureFactCheckModels.Input(
                        101L,
                        102L,
                        50,
                        draft(75)
                );

        assertThatThrownBy(() -> factCheckTool.execute(CONTEXT, input))
                .isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void shouldAssembleFinalReportWithoutNewModelFacts() {
        StructureFactCheckModels.Report check =
                new StructureFactCheckModels.Report(
                        true,
                        List.of("requiredLists"),
                        "A3 结构检查"
                );
        ReportAssemblyModels.Input input = new ReportAssemblyModels.Input(
                101L,
                102L,
                103L,
                75,
                List.of("Java"),
                List.of("Kafka"),
                draft(75),
                check
        );

        ToolArtifactEnvelope<ReportAssemblyModels.Report> envelope = runner.run(
                reportTool,
                CONTEXT,
                input,
                List.of(101L, 102L, 103L),
                RESUME_VERSION,
                JD_VERSION
        );

        assertThat(envelope.toolName()).isEqualTo("report-assembler");
        assertThat(envelope.outputSchema()).isEqualTo("career-agent.final-report");
        assertThat(envelope.data().matchedSkills()).containsExactly("Java");
        assertThat(envelope.data().missingSkills()).containsExactly("Kafka");
        assertThat(envelope.data().optimizedSummary())
                .isEqualTo(draft(75).optimizedSummary());
    }

    @Test
    void reportAssemblerMustRejectFailedStructureCheck() {
        StructureFactCheckModels.Report failed =
                new StructureFactCheckModels.Report(
                        false,
                        List.of("requiredLists"),
                        "结构未通过"
                );
        ReportAssemblyModels.Input input = new ReportAssemblyModels.Input(
                101L,
                102L,
                103L,
                75,
                List.of(),
                List.of(),
                draft(75),
                failed
        );

        assertThatThrownBy(() -> reportTool.execute(CONTEXT, input))
                .isInstanceOf(AgentToolSchemaValidationException.class);
    }

    @Test
    void allNewInputSchemasMustRejectAdditionalPropertiesWithoutLeaks() {
        assertAdditionalPropertyRejected(
                new ResumeDraftModels.Input(
                        13L,
                        "Java 后端岗位",
                        101L,
                        RESUME_VERSION,
                        JD_VERSION,
                        75
                ),
                AgentToolContracts.RESUME_DRAFT_GENERATOR
        );
        assertAdditionalPropertyRejected(
                new StructureFactCheckModels.Input(
                        101L,
                        102L,
                        75,
                        draft(75)
                ),
                AgentToolContracts.STRUCTURE_FACT_CHECKER
        );
        assertAdditionalPropertyRejected(
                new ReportAssemblyModels.Input(
                        101L,
                        102L,
                        103L,
                        75,
                        List.of(),
                        List.of(),
                        draft(75),
                        new StructureFactCheckModels.Report(
                                true,
                                List.of("requiredLists"),
                                "A3 结构检查"
                        )
                ),
                AgentToolContracts.REPORT_ASSEMBLER
        );
    }

    private ResumeDraftModels.Draft draft(int score) {
        return new ResumeDraftModels.Draft(
                "Java 后端候选人",
                List.of("使用 Redis 解决缓存问题"),
                List.of("补充真实量化结果"),
                "LOCAL_DEMO",
                score,
                RESUME_VERSION,
                JD_VERSION
        );
    }

    private void assertAdditionalPropertyRejected(
            Object input,
            AgentToolContract contract
    ) {
        ObjectNode json = objectMapper.valueToTree(input);
        json.put("command", "A3_PRIVATE_CANARY");
        assertThatThrownBy(() -> new AgentJsonSchemaValidator(objectMapper)
                .validate(
                        json,
                        contract.inputSchemaResource(),
                        contract.inputSchema()
                ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageNotContaining("A3_PRIVATE_CANARY");
    }
}
