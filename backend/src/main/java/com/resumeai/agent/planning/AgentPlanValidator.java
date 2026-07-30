package com.resumeai.agent.planning;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentJsonSchemaValidator;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolKey;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** 将无执行权的 Planner 候选转换成规范、有限、可重放的执行计划。 */
@Component
@RequiredArgsConstructor
public class AgentPlanValidator {
    private static final int CONTROL_STEP_COUNT = 2;
    private static final int PLAN_VERSION = 1;
    private static final List<AgentStepType> STABLE_STEP_ORDER = List.of(
            AgentStepType.ANALYZE_JD,
            AgentStepType.EXTRACT_EVIDENCE,
            AgentStepType.ANALYZE_GAP,
            AgentStepType.REWRITE_RESUME,
            AgentStepType.FACT_CHECK,
            AgentStepType.GENERATE_REPORT
    );
    private static final Map<String, Set<String>> REQUIRED_DEPENDENCIES =
            Map.of(
                    "analyze-jd", Set.of(),
                    "extract-evidence", Set.of(),
                    "analyze-gap", Set.of("analyze-jd", "extract-evidence"),
                    "rewrite-resume", Set.of("analyze-gap"),
                    "fact-check", Set.of("analyze-gap", "rewrite-resume"),
                    "generate-report", Set.of("fact-check")
            );

    private final Validator beanValidator;
    private final AgentJsonSchemaValidator schemaValidator;
    private final ObjectMapper objectMapper;
    private final PlanningToolPolicyCatalog catalog;

    public ExecutionPlan validate(
            PlanningInput input,
            PlanCandidate candidate,
            RunBudgetSnapshot budget,
            String plannerVersion,
            String policyVersion
    ) {
        validateInput(input);
        validateCandidate(candidate);
        validateBean(budget, PlanValidationError.PLAN_INPUT_SCHEMA_INVALID);
        if (plannerVersion == null || plannerVersion.isBlank()
                || plannerVersion.length() > 40) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID
            );
        }
        if (policyVersion == null || policyVersion.isBlank()
                || policyVersion.length() > 40) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID
            );
        }

        Map<String, PlanCandidate.Node> nodesById = uniqueNodes(
                input.workflowVersion(),
                candidate
        );
        requireKnownDependencies(nodesById);
        List<PlanCandidate.Node> ordered = topologicalOrder(nodesById);
        requireFixedContract(input.workflowVersion(), ordered);
        requireBudgets(input.workflowVersion(), budget);

        List<PlannedNode> planned = new ArrayList<>();
        for (int index = 0; index < ordered.size(); index++) {
            PlanCandidate.Node candidateNode = ordered.get(index);
            PlanToolPolicy policy = catalog.require(
                    input.workflowVersion(),
                    candidateNode.stepType()
            );
            var descriptor = catalogDescriptor(policy);
            long effectiveTimeout = Math.min(
                    policy.timeoutMs(),
                    budget.stepTimeoutMs()
            );
            int effectiveAttempts = Math.min(
                    policy.maxAttempts(),
                    budget.stepMaxAttempts()
            );
            planned.add(new PlannedNode(
                    CONTROL_STEP_COUNT + index + 1,
                    policy.nodeId(),
                    policy.stepType(),
                    policy.toolKey().name(),
                    policy.toolKey().version(),
                    policy.artifactType(),
                    descriptor.inputSchema(),
                    descriptor.outputSchema(),
                    descriptor.schemaVersion(),
                    candidateNode.dependsOn().stream().sorted().toList(),
                    effectiveTimeout,
                    effectiveAttempts,
                    policy.modelCallCost(),
                    policy.failurePolicy()
            ));
        }
        String registryHash = catalog.registryHash();
        PlanHashMaterial material = new PlanHashMaterial(
                AgentPlanningContracts.VERSION,
                PLAN_VERSION,
                input.workflowVersion(),
                plannerVersion,
                policyVersion,
                PlannerSource.RULE,
                registryHash,
                budget,
                List.copyOf(planned)
        );
        String planHash = hash(material);
        ExecutionPlan plan = new ExecutionPlan(
                material.schemaVersion(),
                material.planVersion(),
                material.workflowVersion(),
                material.plannerVersion(),
                material.policyVersion(),
                material.plannerSource(),
                material.toolRegistryHash(),
                material.budget(),
                material.nodes(),
                planHash
        );
        validateExecutionPlan(plan);
        return plan;
    }

    private void validateInput(PlanningInput input) {
        validateBean(input, PlanValidationError.PLAN_INPUT_SCHEMA_INVALID);
        try {
            schemaValidator.validate(
                    input,
                    AgentPlanningContracts.PLANNING_INPUT_RESOURCE,
                    AgentPlanningContracts.PLANNING_INPUT_SCHEMA
            );
        } catch (AgentToolSchemaValidationException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_INPUT_SCHEMA_INVALID,
                    exception
            );
        }
    }

    private void validateCandidate(PlanCandidate candidate) {
        validateBean(candidate, PlanValidationError.PLAN_SCHEMA_INVALID);
        try {
            schemaValidator.validate(
                    candidate,
                    AgentPlanningContracts.PLAN_CANDIDATE_RESOURCE,
                    AgentPlanningContracts.PLAN_CANDIDATE_SCHEMA
            );
        } catch (AgentToolSchemaValidationException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_SCHEMA_INVALID,
                    exception
            );
        }
    }

    private void validateExecutionPlan(ExecutionPlan plan) {
        validateBean(plan, PlanValidationError.PLAN_SCHEMA_INVALID);
        try {
            schemaValidator.validate(
                    plan,
                    AgentPlanningContracts.EXECUTION_PLAN_RESOURCE,
                    AgentPlanningContracts.EXECUTION_PLAN_SCHEMA
            );
        } catch (AgentToolSchemaValidationException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_SCHEMA_INVALID,
                    exception
            );
        }
    }

    private Map<String, PlanCandidate.Node> uniqueNodes(
            String workflowVersion,
            PlanCandidate candidate
    ) {
        LinkedHashMap<String, PlanCandidate.Node> nodesById =
                new LinkedHashMap<>();
        EnumMap<AgentStepType, PlanCandidate.Node> nodesByType =
                new EnumMap<>(AgentStepType.class);
        for (PlanCandidate.Node node : candidate.nodes()) {
            if (nodesById.putIfAbsent(node.nodeId(), node) != null) {
                throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_DUPLICATE_NODE_ID
                );
            }
            if (nodesByType.putIfAbsent(node.stepType(), node) != null) {
                throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_DUPLICATE_STEP_TYPE
                );
            }
        }
        if (nodesById.size() != catalog.size(workflowVersion)) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_REQUIRED_STEP_MISSING
            );
        }
        return Map.copyOf(nodesById);
    }

    private void requireKnownDependencies(
            Map<String, PlanCandidate.Node> nodesById
    ) {
        for (PlanCandidate.Node node : nodesById.values()) {
            Set<String> dependencies = new HashSet<>();
            for (String dependency : node.dependsOn()) {
                if (!dependencies.add(dependency)
                        || dependency.equals(node.nodeId())
                        || !nodesById.containsKey(dependency)) {
                    throw new AgentPlanValidationException(
                            PlanValidationError.PLAN_DEPENDENCY_INVALID
                    );
                }
            }
        }
    }

    private List<PlanCandidate.Node> topologicalOrder(
            Map<String, PlanCandidate.Node> nodesById
    ) {
        Map<String, Integer> indegree = new HashMap<>();
        Map<String, List<String>> outgoing = new HashMap<>();
        nodesById.keySet().forEach(id -> {
            indegree.put(id, 0);
            outgoing.put(id, new ArrayList<>());
        });
        for (PlanCandidate.Node node : nodesById.values()) {
            for (String dependency : node.dependsOn()) {
                indegree.compute(node.nodeId(), (ignored, value) -> value + 1);
                outgoing.get(dependency).add(node.nodeId());
            }
        }
        Map<AgentStepType, Integer> rank = new EnumMap<>(AgentStepType.class);
        for (int index = 0; index < STABLE_STEP_ORDER.size(); index++) {
            rank.put(STABLE_STEP_ORDER.get(index), index);
        }
        Comparator<String> stable = Comparator
                .comparingInt((String id) -> rank.getOrDefault(
                        nodesById.get(id).stepType(),
                        Integer.MAX_VALUE
                ))
                .thenComparing(id -> id);
        PriorityQueue<String> ready = new PriorityQueue<>(stable);
        indegree.forEach((id, value) -> {
            if (value == 0) {
                ready.add(id);
            }
        });
        List<PlanCandidate.Node> result = new ArrayList<>();
        while (!ready.isEmpty()) {
            String id = ready.remove();
            result.add(nodesById.get(id));
            outgoing.get(id).stream().sorted(stable).forEach(next -> {
                int remaining = indegree.compute(
                        next,
                        (ignored, value) -> value - 1
                );
                if (remaining == 0) {
                    ready.add(next);
                }
            });
        }
        if (result.size() != nodesById.size()) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_CYCLE_DETECTED
            );
        }
        return List.copyOf(result);
    }

    private void requireFixedContract(
            String workflowVersion,
            List<PlanCandidate.Node> nodes
    ) {
        Set<AgentStepType> foundTypes = new LinkedHashSet<>();
        for (PlanCandidate.Node node : nodes) {
            PlanToolPolicy policy = catalog.require(
                    workflowVersion,
                    node.stepType()
            );
            foundTypes.add(node.stepType());
            if (!policy.nodeId().equals(node.nodeId())) {
                throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_NODE_ID_MISMATCH
                );
            }
            AgentToolKey candidateKey = new AgentToolKey(
                    node.toolName(),
                    node.toolVersion()
            );
            if (!policy.toolKey().equals(candidateKey)) {
                throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_UNKNOWN_TOOL
                );
            }
            catalog.requireRegistered(candidateKey);
            if (!requiredDependencies(workflowVersion, policy.nodeId())
                    .equals(Set.copyOf(node.dependsOn()))) {
                throw new AgentPlanValidationException(
                        PlanValidationError.PLAN_DEPENDENCY_INVALID
                );
            }
        }
        if (!foundTypes.equals(Set.copyOf(STABLE_STEP_ORDER))) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_REQUIRED_STEP_MISSING
            );
        }
    }

    private void requireBudgets(
            String workflowVersion,
            RunBudgetSnapshot budget
    ) {
        int totalSteps = CONTROL_STEP_COUNT + catalog.size(workflowVersion);
        if (totalSteps > budget.maxSteps()) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_STEP_LIMIT_EXCEEDED
            );
        }
        int toolCalls = catalog.policies(workflowVersion).stream()
                .mapToInt(policy -> Math.min(
                        policy.maxAttempts(),
                        budget.stepMaxAttempts()
                ))
                .sum();
        if (toolCalls > budget.maxToolCalls()) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_TOOL_BUDGET_EXCEEDED
            );
        }
        int modelCalls = catalog.policies(workflowVersion).stream()
                .mapToInt(policy ->
                        Math.min(
                                policy.maxAttempts(),
                                budget.stepMaxAttempts()
                        ) * policy.modelCallCost())
                .sum();
        if (modelCalls > budget.maxModelCalls()) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_MODEL_BUDGET_EXCEEDED
            );
        }
        long worstRuntime;
        try {
            worstRuntime = catalog.policies(workflowVersion).stream()
                    .mapToLong(policy -> Math.multiplyExact(
                            Math.min(
                                    policy.timeoutMs(),
                                    budget.stepTimeoutMs()
                            ),
                            Math.min(
                                    policy.maxAttempts(),
                                    budget.stepMaxAttempts()
                            )
                    ))
                    .reduce(0L, Math::addExact);
        } catch (ArithmeticException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_DEADLINE_INFEASIBLE,
                    exception
            );
        }
        if (worstRuntime > budget.runTimeoutMs()) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_DEADLINE_INFEASIBLE
            );
        }
    }

    private Set<String> requiredDependencies(
            String workflowVersion,
            String nodeId
    ) {
        if (com.resumeai.agent.config.AgentRuntimeProperties
                .FACT_HUMAN_WORKFLOW_VERSION.equals(workflowVersion)
                && "fact-check".equals(nodeId)) {
            return Set.of(
                    "extract-evidence",
                    "analyze-gap",
                    "rewrite-resume"
            );
        }
        return REQUIRED_DEPENDENCIES.get(nodeId);
    }

    private AgentToolContract catalogDescriptor(
            PlanToolPolicy policy
    ) {
        try {
            return catalog.requireRegistered(policy.toolKey()).contract();
        } catch (RuntimeException exception) {
            throw new AgentPlanValidationException(
                    PlanValidationError.PLAN_UNKNOWN_TOOL,
                    exception
            );
        }
    }

    private void validateBean(Object value, PlanValidationError error) {
        if (value == null) {
            throw new AgentPlanValidationException(error);
        }
        Set<ConstraintViolation<Object>> violations = beanValidator.validate(value);
        if (!violations.isEmpty()) {
            throw new AgentPlanValidationException(error);
        }
    }

    private String hash(PlanHashMaterial material) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(material);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json));
        } catch (Exception exception) {
            throw new IllegalStateException("无法计算执行计划哈希", exception);
        }
    }

    private record PlanHashMaterial(
            String schemaVersion,
            int planVersion,
            String workflowVersion,
            String plannerVersion,
            String policyVersion,
            PlannerSource plannerSource,
            String toolRegistryHash,
            RunBudgetSnapshot budget,
            List<PlannedNode> nodes
    ) {
    }
}
