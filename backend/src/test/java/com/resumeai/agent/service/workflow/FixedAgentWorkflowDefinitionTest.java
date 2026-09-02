package com.resumeai.agent.service.workflow;

import com.resumeai.agent.workflow.AgentStepDefinition;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContracts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 版本化工作流定义的顺序、映射和历史兼容测试。 */
class FixedAgentWorkflowDefinitionTest {
    private FixedAgentWorkflowDefinition workflow;

    @BeforeEach
    void setUp() {
        workflow = new FixedAgentWorkflowDefinition(new AgentRuntimeProperties());
    }

    @Test
    void shouldDefineEightContiguousA3StepsWithTheirCheckpointArtifacts() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        );
        FixedAgentWorkflowDefinition v3 =
                new FixedAgentWorkflowDefinition(properties);

        assertThat(v3.totalSteps()).isEqualTo(8);
        assertThat(v3.steps())
                .extracting(AgentStepDefinition::stepNo)
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(v3.steps())
                .extracting(AgentStepDefinition::stepType)
                .containsExactly(
                        AgentStepType.VALIDATE_GOAL,
                        AgentStepType.PLAN,
                        AgentStepType.ANALYZE_JD,
                        AgentStepType.EXTRACT_EVIDENCE,
                        AgentStepType.ANALYZE_GAP,
                        AgentStepType.REWRITE_RESUME,
                        AgentStepType.FACT_CHECK,
                        AgentStepType.GENERATE_REPORT
                );
        assertThat(v3.steps())
                .extracting(AgentStepDefinition::artifactType)
                .containsExactly(
                        AgentArtifactType.GOAL_VALIDATION,
                        AgentArtifactType.EXECUTION_PLAN,
                        AgentArtifactType.JD_PROFILE,
                        AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                        AgentArtifactType.GAP_ANALYSIS,
                        AgentArtifactType.REWRITE_DRAFT,
                        AgentArtifactType.FACT_CHECK_REPORT,
                        AgentArtifactType.FINAL_REPORT
                );
        assertThat(v3.steps())
                .extracting(AgentStepDefinition::inputSummary)
                .allSatisfy(summary -> assertThat(summary).isNotBlank());
        assertThat(v3.require(1).toolContract()).isNull();
        assertThat(v3.require(2).toolContract()).isNull();
        assertThat(v3.require(3).toolContract())
                .isEqualTo(AgentToolContracts.JD_ANALYZER);
        assertThat(v3.require(4).toolContract())
                .isEqualTo(AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR);
        assertThat(v3.require(5).toolContract())
                .isEqualTo(AgentToolContracts.GAP_ANALYZER);
        assertThat(v3.require(6).toolContract())
                .isEqualTo(AgentToolContracts.RESUME_DRAFT_GENERATOR);
        assertThat(v3.require(7).toolContract())
                .isEqualTo(AgentToolContracts.STRUCTURE_FACT_CHECKER);
        assertThat(v3.require(8).toolContract())
                .isEqualTo(AgentToolContracts.REPORT_ASSEMBLER);
    }

    @Test
    void shouldResolveStepsByTheirOneBasedNumber() {
        for (int stepNo = 1; stepNo <= workflow.totalSteps(); stepNo++) {
            assertThat(workflow.require(stepNo)).isSameAs(workflow.steps().get(stepNo - 1));
        }
    }

    @Test
    void shouldRejectUnknownStepNumbers() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> workflow.require(0))
                .withMessageContaining("0");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> workflow.require(9))
                .withMessageContaining("9");
    }

    @Test
    void shouldExposeAnImmutableWorkflowPlan() {
        List<AgentStepDefinition> steps = workflow.steps();

        assertThatThrownBy(() -> steps.remove(0))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldKeepHistoricalA2SevenStepDefinitionQueryable() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        );
        FixedAgentWorkflowDefinition historical =
                new FixedAgentWorkflowDefinition(properties);

        assertThat(historical.totalSteps()).isEqualTo(7);
        assertThat(historical.steps())
                .extracting(AgentStepDefinition::stepType)
                .doesNotContain(AgentStepType.PLAN);
        assertThat(historical.bootstrapSteps(
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        )).hasSize(7);
    }

    @Test
    void shouldOnlyBootstrapControlStepsForA3() {
        assertThat(workflow.bootstrapSteps(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION
        ))
                .extracting(AgentStepDefinition::stepType)
                .containsExactly(AgentStepType.VALIDATE_GOAL, AgentStepType.PLAN);
    }

    @Test
    void shouldKeepV3ContractsAndExposeIndependentV4FactContracts() {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        FixedAgentWorkflowDefinition v4 =
                new FixedAgentWorkflowDefinition(properties);

        assertThat(v4.isControlled(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        )).isTrue();
        assertThat(v4.isFactHuman(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        )).isTrue();
        assertThat(v4.require(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION,
                7
        ).toolContract()).isEqualTo(
                AgentToolContracts.EVIDENCE_FACT_CHECKER
        );
        assertThat(v4.require(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION,
                8
        ).toolContract()).isEqualTo(
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        );
        assertThat(v4.require(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION,
                7
        ).toolContract()).isEqualTo(
                AgentToolContracts.STRUCTURE_FACT_CHECKER
        );
        assertThat(v4.bootstrapSteps(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        ))
                .extracting(AgentStepDefinition::stepType)
                .containsExactly(
                        AgentStepType.VALIDATE_GOAL,
                        AgentStepType.PLAN
                );
    }
}
