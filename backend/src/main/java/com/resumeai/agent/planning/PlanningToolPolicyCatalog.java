package com.resumeai.agent.planning;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolDescriptor;
import com.resumeai.agent.tool.AgentToolKey;
import com.resumeai.agent.tool.AgentToolRegistry;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Planner 可选择的服务端白名单。
 *
 * <p>候选计划不能覆盖这里的超时、尝试次数、模型成本或 Artifact 类型。</p>
 */
@Component
public class PlanningToolPolicyCatalog {
    private static final List<PlanToolPolicy> V3_POLICIES = policies(
            AgentToolContracts.STRUCTURE_FACT_CHECKER,
            AgentToolContracts.REPORT_ASSEMBLER,
            1
    );
    private static final List<PlanToolPolicy> V4_POLICIES = policies(
            AgentToolContracts.EVIDENCE_FACT_CHECKER,
            AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER,
            2
    );

    private static List<PlanToolPolicy> policies(
            AgentToolContract factChecker,
            AgentToolContract reportAssembler,
            int factCheckAttempts
    ) {
        return List.of(
            policy(
                    "analyze-jd",
                    AgentStepType.ANALYZE_JD,
                    AgentToolContracts.JD_ANALYZER,
                    AgentArtifactType.JD_PROFILE,
                    5_000,
                    1,
                    0
            ),
            policy(
                    "extract-evidence",
                    AgentStepType.EXTRACT_EVIDENCE,
                    AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR,
                    AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT,
                    10_000,
                    1,
                    0
            ),
            policy(
                    "analyze-gap",
                    AgentStepType.ANALYZE_GAP,
                    AgentToolContracts.GAP_ANALYZER,
                    AgentArtifactType.GAP_ANALYSIS,
                    5_000,
                    1,
                    0
            ),
            policy(
                    "rewrite-resume",
                    AgentStepType.REWRITE_RESUME,
                    AgentToolContracts.RESUME_DRAFT_GENERATOR,
                    AgentArtifactType.REWRITE_DRAFT,
                    45_000,
                    2,
                    1
            ),
            policy(
                    "fact-check",
                    AgentStepType.FACT_CHECK,
                    factChecker,
                    AgentArtifactType.FACT_CHECK_REPORT,
                    5_000,
                    factCheckAttempts,
                    0
            ),
            policy(
                    "generate-report",
                    AgentStepType.GENERATE_REPORT,
                    reportAssembler,
                    AgentArtifactType.FINAL_REPORT,
                    5_000,
                    1,
                    0
            )
        );
    }

    private final Map<AgentStepType, PlanToolPolicy> v3ByStepType;
    private final Map<AgentStepType, PlanToolPolicy> v4ByStepType;
    private final AgentToolRegistry registry;

    public PlanningToolPolicyCatalog(AgentToolRegistry registry) {
        this.registry = registry;
        this.v3ByStepType = validatePolicies(V3_POLICIES);
        this.v4ByStepType = validatePolicies(V4_POLICIES);
    }

    private Map<AgentStepType, PlanToolPolicy> validatePolicies(
            List<PlanToolPolicy> policies
    ) {
        EnumMap<AgentStepType, PlanToolPolicy> values =
                new EnumMap<>(AgentStepType.class);
        for (PlanToolPolicy policy : policies) {
            if (values.put(policy.stepType(), policy) != null) {
                throw new IllegalStateException("Planner Step 白名单重复");
            }
            // 应用启动时失败关闭，不能等到真实 Run 才发现工具未注册。
            AgentToolDescriptor actual = registry.require(policy.toolKey());
            if (!policy.toolContract().equals(actual.contract())) {
                throw new IllegalStateException(
                        "Planner 白名单工具契约与实际注册 Bean 不一致"
                );
            }
        }
        return Map.copyOf(values);
    }

    /** A3 兼容入口；新代码应显式传入持久化 workflowVersion。 */
    public PlanToolPolicy require(AgentStepType stepType) {
        return require(
                AgentRuntimeProperties.CONTROLLED_WORKFLOW_VERSION,
                stepType
        );
    }

    public PlanToolPolicy require(
            String workflowVersion,
            AgentStepType stepType
    ) {
        PlanToolPolicy policy = byWorkflow(workflowVersion).get(stepType);
        if (policy == null) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_UNKNOWN_STEP_TYPE
            );
        }
        return policy;
    }

    public List<PlanToolPolicy> policies() {
        return V3_POLICIES;
    }

    public List<PlanToolPolicy> policies(String workflowVersion) {
        if (AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                workflowVersion
        )) {
            return V4_POLICIES;
        }
        requireControlled(workflowVersion);
        return V3_POLICIES;
    }

    public int size() {
        return V3_POLICIES.size();
    }

    public int size(String workflowVersion) {
        return policies(workflowVersion).size();
    }

    public String registryHash() {
        return registry.registryHash();
    }

    public AgentToolDescriptor requireRegistered(AgentToolKey key) {
        try {
            return registry.require(key);
        } catch (RuntimeException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_UNKNOWN_TOOL,
                    exception
            );
        }
    }

    private Map<AgentStepType, PlanToolPolicy> byWorkflow(
            String workflowVersion
    ) {
        if (AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                workflowVersion
        )) {
            return v4ByStepType;
        }
        requireControlled(workflowVersion);
        return v3ByStepType;
    }

    private void requireControlled(String workflowVersion) {
        if (!AgentRuntimeProperties.isControlledWorkflowVersion(
                workflowVersion
        )) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID
            );
        }
    }

    private static PlanToolPolicy policy(
            String nodeId,
            AgentStepType stepType,
            AgentToolContract contract,
            AgentArtifactType artifactType,
            long timeoutMs,
            int maxAttempts,
            int modelCallCost
    ) {
        return new PlanToolPolicy(
                nodeId,
                stepType,
                AgentToolKey.from(contract),
                contract,
                artifactType,
                timeoutMs,
                maxAttempts,
                modelCallCost,
                FailurePolicy.RETRY_THEN_FAIL
        );
    }
}
