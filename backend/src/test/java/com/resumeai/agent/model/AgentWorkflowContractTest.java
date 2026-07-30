package com.resumeai.agent.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A1 固定工作流的协议测试。
 *
 * <p>枚举顺序会被持久化为 step_no，因此调整顺序属于协议变更，必须同步升级
 * workflow version，不能静默改变。</p>
 */
class AgentWorkflowContractTest {

    @Test
    void shouldExposeA3StepTypesWithoutTreatingEnumOrderAsHistoricalStepNumbers() {
        assertThat(AgentStepType.values()).containsExactly(
                AgentStepType.VALIDATE_GOAL,
                AgentStepType.PLAN,
                AgentStepType.ANALYZE_JD,
                AgentStepType.EXTRACT_EVIDENCE,
                AgentStepType.ANALYZE_GAP,
                AgentStepType.REWRITE_RESUME,
                AgentStepType.FACT_CHECK,
                AgentStepType.GENERATE_REPORT
        );
    }

    @Test
    void shouldDefineOneImmutableArtifactTypeForEveryStep() {
        assertThat(AgentArtifactType.values()).containsExactly(
                AgentArtifactType.GOAL_VALIDATION,
                AgentArtifactType.EXECUTION_PLAN,
                AgentArtifactType.JD_PROFILE,
                AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                AgentArtifactType.GAP_ANALYSIS,
                AgentArtifactType.REWRITE_DRAFT,
                AgentArtifactType.FACT_CHECK_REPORT,
                AgentArtifactType.FINAL_REPORT
        );
        assertThat(AgentArtifactType.values()).hasSameSizeAs(AgentStepType.values());
    }

    @Test
    void shouldUseWaitingHumanAsTheOnlyHumanInteractionStatusTerm() {
        assertThat(AgentRunStatus.values())
                .extracting(Enum::name)
                .contains("WAITING_HUMAN")
                .doesNotContain("WAITING_USER", "PLANNING");
        assertThat(AgentStepStatus.values())
                .extracting(Enum::name)
                .contains("WAITING_HUMAN")
                .doesNotContain("WAITING_USER");
    }
}
