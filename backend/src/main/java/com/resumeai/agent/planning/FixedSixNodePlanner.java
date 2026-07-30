package com.resumeai.agent.planning;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.aijob.model.AiJobType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A3 的确定性 Planner。
 *
 * <p>它只根据可信目标枚举选择固定有限图，不读取原始简历和 JD。</p>
 */
@Component
public class FixedSixNodePlanner {

    public PlanCandidate create(PlanningInput input) {
        if (input == null || input.goalType() != AiJobType.RESUME_OPTIMIZATION) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID
            );
        }
        return new PlanCandidate(
                AgentPlanningContracts.VERSION,
                List.of(
                        node(
                                "analyze-jd",
                                AgentStepType.ANALYZE_JD,
                                contract(input, AgentStepType.ANALYZE_JD),
                                List.of()
                        ),
                        node(
                                "extract-evidence",
                                AgentStepType.EXTRACT_EVIDENCE,
                                contract(input, AgentStepType.EXTRACT_EVIDENCE),
                                List.of()
                        ),
                        node(
                                "analyze-gap",
                                AgentStepType.ANALYZE_GAP,
                                contract(input, AgentStepType.ANALYZE_GAP),
                                List.of("analyze-jd", "extract-evidence")
                        ),
                        node(
                                "rewrite-resume",
                                AgentStepType.REWRITE_RESUME,
                                contract(input, AgentStepType.REWRITE_RESUME),
                                List.of("analyze-gap")
                        ),
                        node(
                                "fact-check",
                                AgentStepType.FACT_CHECK,
                                contract(input, AgentStepType.FACT_CHECK),
                                factDependencies(input.workflowVersion())
                        ),
                        node(
                                "generate-report",
                                AgentStepType.GENERATE_REPORT,
                                contract(input, AgentStepType.GENERATE_REPORT),
                                List.of("fact-check")
                        )
                )
        );
    }

    private AgentToolContract contract(
            PlanningInput input,
            AgentStepType stepType
    ) {
        if (AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                input.workflowVersion()
        )) {
            return switch (stepType) {
                case FACT_CHECK -> AgentToolContracts.EVIDENCE_FACT_CHECKER;
                case GENERATE_REPORT ->
                        AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER;
                case ANALYZE_JD -> AgentToolContracts.JD_ANALYZER;
                case EXTRACT_EVIDENCE ->
                        AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR;
                case ANALYZE_GAP -> AgentToolContracts.GAP_ANALYZER;
                case REWRITE_RESUME ->
                        AgentToolContracts.RESUME_DRAFT_GENERATOR;
                default -> throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_UNKNOWN_STEP_TYPE
                );
            };
        }
        if (!AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION.equals(
                input.workflowVersion()
        )) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID
            );
        }
        return switch (stepType) {
            case ANALYZE_JD -> AgentToolContracts.JD_ANALYZER;
            case EXTRACT_EVIDENCE ->
                    AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR;
            case ANALYZE_GAP -> AgentToolContracts.GAP_ANALYZER;
            case REWRITE_RESUME -> AgentToolContracts.RESUME_DRAFT_GENERATOR;
            case FACT_CHECK -> AgentToolContracts.STRUCTURE_FACT_CHECKER;
            case GENERATE_REPORT -> AgentToolContracts.REPORT_ASSEMBLER;
            default -> throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_UNKNOWN_STEP_TYPE
            );
        };
    }

    private List<String> factDependencies(String workflowVersion) {
        if (AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                workflowVersion
        )) {
            return List.of(
                    "extract-evidence",
                    "analyze-gap",
                    "rewrite-resume"
            );
        }
        return List.of("analyze-gap", "rewrite-resume");
    }

    private PlanCandidate.Node node(
            String id,
            AgentStepType type,
            AgentToolContract contract,
            List<String> dependencies
    ) {
        return new PlanCandidate.Node(
                id,
                type,
                contract.toolName(),
                contract.toolVersion(),
                dependencies
        );
    }
}
