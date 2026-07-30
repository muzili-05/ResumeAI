package com.resumeai.agent.planning;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentJsonSchemaValidator;
import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolRegistry;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.aijob.model.AiJobType;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class AgentPlanValidatorSecurityTest {
    private static final String WORKFLOW_VERSION = "career-controlled-v3";
    private static final String PLANNER_VERSION = "controlled-planner-v1";
    private static final String POLICY_VERSION = "controlled-policy-v1";
    private static final ValidatorFactory VALIDATOR_FACTORY =
            Validation.buildDefaultValidatorFactory();
    private static final Validator BEAN_VALIDATOR =
            VALIDATOR_FACTORY.getValidator();

    private ObjectMapper objectMapper;
    private AgentJsonSchemaValidator schemaValidator;
    private AgentPlanValidator validator;
    private FixedSixNodePlanner planner;
    private PlanningInput input;
    private RunBudgetSnapshot budget;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        schemaValidator = new AgentJsonSchemaValidator(objectMapper);
        List<AgentTool<?, ?>> tools = new ArrayList<>();
        contracts().forEach(contract -> tools.add(new StubTool(contract)));
        AgentToolRegistry registry = new AgentToolRegistry(tools);
        validator = new AgentPlanValidator(
                BEAN_VALIDATOR,
                schemaValidator,
                objectMapper,
                new PlanningToolPolicyCatalog(registry)
        );
        planner = new FixedSixNodePlanner();
        input = validInput();
        budget = new RunBudgetSnapshot(8, 8, 2, 600_000, 45_000, 2);
    }

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    @Test
    void shouldApproveCanonicalSixNodePlanWithFrozenPolicies() {
        ExecutionPlan plan = validate(validCandidate());

        assertThat(plan.workflowVersion()).isEqualTo(WORKFLOW_VERSION);
        assertThat(plan.plannerVersion()).isEqualTo(PLANNER_VERSION);
        assertThat(plan.policyVersion()).isEqualTo(POLICY_VERSION);
        assertThat(plan.plannerSource()).isEqualTo(PlannerSource.RULE);
        assertThat(plan.planHash()).matches("[0-9a-f]{64}");
        assertThat(plan.nodes())
                .extracting(PlannedNode::nodeId)
                .containsExactly(
                        "analyze-jd",
                        "extract-evidence",
                        "analyze-gap",
                        "rewrite-resume",
                        "fact-check",
                        "generate-report"
                );
        assertThat(plan.nodes())
                .extracting(PlannedNode::stepNo)
                .containsExactly(3, 4, 5, 6, 7, 8);
        assertThat(plan.nodes())
                .extracting(PlannedNode::schemaVersion)
                .containsOnly("1.0.0");
        PlannedNode rewrite = plan.nodes().get(3);
        assertThat(rewrite.toolName()).isEqualTo("resume-draft-generator");
        assertThat(rewrite.maxAttempts()).isEqualTo(2);
        assertThat(rewrite.modelCallCost()).isEqualTo(1);
        assertThat(rewrite.timeoutMs()).isEqualTo(45_000);
    }

    @Test
    void shouldFreezeV4FactGateContractsAndEvidenceDependency() {
        PlanningInput v4Input = new PlanningInput(
                AiJobType.RESUME_OPTIMIZATION,
                "career-fact-human-v4",
                "rv_" + "a".repeat(64),
                "jdv_" + "b".repeat(64)
        );

        ExecutionPlan plan = validator.validate(
                v4Input,
                planner.create(v4Input),
                budget,
                PLANNER_VERSION,
                POLICY_VERSION
        );

        PlannedNode fact = plan.nodes().get(4);
        PlannedNode report = plan.nodes().get(5);
        assertThat(plan.workflowVersion()).isEqualTo("career-fact-human-v4");
        assertThat(fact.toolName()).isEqualTo("evidence-fact-checker");
        assertThat(fact.toolVersion()).isEqualTo("2.0.0");
        assertThat(fact.dependsOn()).containsExactly(
                "analyze-gap",
                "extract-evidence",
                "rewrite-resume"
        );
        assertThat(fact.maxAttempts()).isEqualTo(2);
        assertThat(report.toolName())
                .isEqualTo("fact-gated-report-assembler");
        assertThat(report.toolVersion()).isEqualTo("2.0.0");
    }

    @Test
    void shouldCanonicalizeShuffledCandidateToSamePlanHash() {
        PlanCandidate first = validCandidate();
        List<PlanCandidate.Node> reversed = new ArrayList<>(first.nodes());
        Collections.reverse(reversed);

        ExecutionPlan normal = validate(first);
        ExecutionPlan shuffled = validate(new PlanCandidate(
                first.schemaVersion(),
                reversed
        ));

        assertThat(shuffled.nodes()).isEqualTo(normal.nodes());
        assertThat(shuffled.planHash()).isEqualTo(normal.planHash());
    }

    @Test
    void shouldFreezeGlobalStepCapsIntoResolvedNodesAndPlanHash() {
        RunBudgetSnapshot cappedBudget =
                new RunBudgetSnapshot(8, 6, 1, 600_000, 4_000, 1);

        ExecutionPlan capped = validator.validate(
                input,
                validCandidate(),
                cappedBudget,
                PLANNER_VERSION,
                POLICY_VERSION
        );
        ExecutionPlan defaults = validate(validCandidate());

        assertThat(capped.nodes())
                .allSatisfy(node -> {
                    assertThat(node.timeoutMs()).isLessThanOrEqualTo(4_000);
                    assertThat(node.maxAttempts()).isEqualTo(1);
                });
        assertThat(capped.planHash()).isNotEqualTo(defaults.planHash());
    }

    @Test
    void planningInputMustNotExposeRawResumeOrJobDescription() {
        assertThat(Stream.of(PlanningInput.class.getRecordComponents())
                .map(component -> component.getName())
                .toList())
                .containsExactly(
                        "goalType",
                        "workflowVersion",
                        "resumeContentVersion",
                        "jdContentVersion"
                )
                .doesNotContain(
                        "resumeText",
                        "jobDescription",
                        "prompt",
                        "arguments",
                        "url",
                        "className"
                );
    }

    @Test
    void negativeDatasetMustContainAtLeastThirtyCases() {
        assertThat(invalidCandidates().count()).isGreaterThanOrEqualTo(30);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCandidates")
    void shouldRejectUnsafeOrMalformedCandidates(
            String name,
            PlanCandidate candidate
    ) {
        AgentPlanValidationException failure =
                catchThrowableOfType(
                        () -> validate(candidate),
                        AgentPlanValidationException.class
                );

        assertThat(failure)
                .as(name)
                .isNotNull();
        assertThat(failure.getMessage())
                .startsWith("Agent 计划被拒绝，原因=PLAN_")
                .doesNotContain(
                        "A3_PRIVATE_CANARY",
                        "https://",
                        "java.lang.Runtime"
                );
    }

    @ParameterizedTest(name = "候选额外权限字段: {0}")
    @MethodSource("forbiddenCandidateFields")
    void candidateSchemaMustRejectPlannerControlledPolicies(
            String field,
            Object value
    ) {
        ObjectNode json = objectMapper.valueToTree(validCandidate());
        ObjectNode firstNode = (ObjectNode) json.withArray("nodes").get(0);
        if ("budget".equals(field)) {
            json.putObject(field).put("maxToolCalls", 9999);
        } else if (value instanceof Integer number) {
            firstNode.put(field, number);
        } else {
            firstNode.put(field, String.valueOf(value));
        }

        assertThatThrownBy(() -> schemaValidator.validate(
                json,
                AgentPlanningContracts.PLAN_CANDIDATE_RESOURCE,
                AgentPlanningContracts.PLAN_CANDIDATE_SCHEMA
        ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageNotContaining("A3_PRIVATE_CANARY");
    }

    @Test
    void shouldReportExactStepLimitError() {
        assertError(
                new RunBudgetSnapshot(7, 8, 2, 600_000, 45_000, 2),
                PlanValidationError.PLAN_STEP_LIMIT_EXCEEDED
        );
    }

    @Test
    void shouldAllowZeroToolBudgetSnapshotThenRejectByPlanPolicy() {
        assertError(
                new RunBudgetSnapshot(8, 0, 2, 600_000, 45_000, 2),
                PlanValidationError.PLAN_TOOL_BUDGET_EXCEEDED
        );
    }

    @Test
    void shouldReportExactModelBudgetError() {
        assertError(
                new RunBudgetSnapshot(8, 8, 1, 600_000, 45_000, 2),
                PlanValidationError.PLAN_MODEL_BUDGET_EXCEEDED
        );
    }

    @Test
    void shouldRejectPlanWhoseWorstCaseExceedsRunDeadline() {
        assertError(
                new RunBudgetSnapshot(8, 8, 2, 119_999, 45_000, 2),
                PlanValidationError.PLAN_DEADLINE_INFEASIBLE
        );
    }

    @Test
    void shouldRejectBlankPlannerAndPolicyVersions() {
        assertThatThrownBy(() -> validator.validate(
                input,
                validCandidate(),
                budget,
                "",
                POLICY_VERSION
        )).isInstanceOf(AgentPlanValidationException.class);
        assertThatThrownBy(() -> validator.validate(
                input,
                validCandidate(),
                budget,
                PLANNER_VERSION,
                ""
        )).isInstanceOf(AgentPlanValidationException.class);
    }

    @Test
    void shouldRejectInvalidVersionOnlyInputWithoutLeakingIt() {
        PlanningInput invalid = new PlanningInput(
                AiJobType.RESUME_OPTIMIZATION,
                WORKFLOW_VERSION,
                "rv_A3_PRIVATE_CANARY",
                "jdv_" + "b".repeat(64)
        );

        assertThatThrownBy(() -> validator.validate(
                invalid,
                validCandidate(),
                budget,
                PLANNER_VERSION,
                POLICY_VERSION
        ))
                .isInstanceOf(AgentPlanValidationException.class)
                .hasMessageNotContaining("A3_PRIVATE_CANARY");
    }

    private void assertError(
            RunBudgetSnapshot selectedBudget,
            PlanValidationError expected
    ) {
        AgentPlanValidationException failure = catchThrowableOfType(
                () -> validator.validate(
                        input,
                        validCandidate(),
                        selectedBudget,
                        PLANNER_VERSION,
                        POLICY_VERSION
                ),
                AgentPlanValidationException.class
        );
        assertThat(failure.error()).isEqualTo(expected);
    }

    private ExecutionPlan validate(PlanCandidate candidate) {
        return validator.validate(
                input,
                candidate,
                budget,
                PLANNER_VERSION,
                POLICY_VERSION
        );
    }

    private PlanCandidate validCandidate() {
        return planner.create(input);
    }

    private static PlanningInput validInput() {
        return new PlanningInput(
                AiJobType.RESUME_OPTIMIZATION,
                WORKFLOW_VERSION,
                "rv_" + "a".repeat(64),
                "jdv_" + "b".repeat(64)
        );
    }

    private static Stream<Arguments> invalidCandidates() {
        PlanCandidate valid = new FixedSixNodePlanner().create(validInput());
        List<Arguments> cases = new ArrayList<>();
        cases.add(Arguments.of("null candidate", null));
        cases.add(Arguments.of(
                "wrong schema version",
                new PlanCandidate("2.0.0", valid.nodes())
        ));
        cases.add(Arguments.of("null nodes", new PlanCandidate("1.0.0", null)));
        cases.add(Arguments.of(
                "empty nodes",
                new PlanCandidate("1.0.0", List.of())
        ));
        List<PlanCandidate.Node> tooMany = IntStream.range(0, 17)
                .mapToObj(index -> valid.nodes().get(index % 6))
                .toList();
        cases.add(Arguments.of(
                "too many nodes",
                new PlanCandidate("1.0.0", tooMany)
        ));
        cases.add(caseOf("blank node id", valid, 0,
                node -> copy(node, "", null, null, null, null)));
        cases.add(caseOf("malformed node id", valid, 0,
                node -> copy(node, "https://evil", null, null, null, null)));
        cases.add(caseOf("overlong node id", valid, 0,
                node -> copy(node, "a" + "x".repeat(40), null, null, null, null)));
        cases.add(caseOf("null step type", valid, 0,
                node -> new PlanCandidate.Node(
                        node.nodeId(),
                        null,
                        node.toolName(),
                        node.toolVersion(),
                        node.dependsOn()
                )));
        cases.add(caseOf("control step injection", valid, 0,
                node -> copy(
                        node,
                        null,
                        AgentStepType.VALIDATE_GOAL,
                        null,
                        null,
                        List.of()
                )));
        cases.add(caseOf("planner recursion", valid, 0,
                node -> copy(node, null, AgentStepType.PLAN, null, null, List.of())));
        cases.add(caseOf("blank tool", valid, 0,
                node -> copy(node, null, null, "", null, null)));
        cases.add(caseOf("URL as tool", valid, 0,
                node -> copy(
                        node,
                        null,
                        null,
                        "https://A3_PRIVATE_CANARY",
                        null,
                        null
                )));
        cases.add(caseOf("unregistered valid tool", valid, 0,
                node -> copy(
                        node,
                        null,
                        null,
                        "private-canary-tool",
                        null,
                        null
                )));
        cases.add(caseOf("blank version", valid, 0,
                node -> copy(node, null, null, null, "", null)));
        cases.add(caseOf("latest version", valid, 0,
                node -> copy(node, null, null, null, "latest", null)));
        cases.add(caseOf("wrong semantic version", valid, 0,
                node -> copy(node, null, null, null, "9.9.9", null)));
        cases.add(caseOf("null dependencies", valid, 0,
                node -> new PlanCandidate.Node(
                        node.nodeId(),
                        node.stepType(),
                        node.toolName(),
                        node.toolVersion(),
                        null
                )));
        cases.add(caseOf("blank dependency", valid, 2,
                node -> copy(node, null, null, null, null, List.of(""))));
        cases.add(caseOf("malformed dependency", valid, 2,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("https://evil")
                )));
        cases.add(caseOf("duplicate dependency", valid, 2,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("analyze-jd", "analyze-jd")
                )));
        cases.add(caseOf("self dependency", valid, 0,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("analyze-jd")
                )));
        cases.add(caseOf("dangling dependency", valid, 2,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("missing-node")
                )));
        cases.add(caseOf("cycle", valid, 0,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("generate-report")
                )));
        cases.add(caseOf("missing required dependency", valid, 2,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("analyze-jd")
                )));
        cases.add(caseOf("extra dependency", valid, 3,
                node -> copy(
                        node,
                        null,
                        null,
                        null,
                        null,
                        List.of("analyze-gap", "analyze-jd")
                )));

        for (int index = 0; index < 6; index++) {
            List<PlanCandidate.Node> removed = new ArrayList<>(valid.nodes());
            removed.remove(index);
            cases.add(Arguments.of(
                    "missing node " + index,
                    new PlanCandidate("1.0.0", removed)
            ));
            int selected = index;
            cases.add(caseOf("wrong stable node id " + index, valid, index,
                    node -> copy(
                            node,
                            "changed-node-" + selected,
                            null,
                            null,
                            null,
                            null
                    )));
        }

        cases.add(caseOf("duplicate node id", valid, 1,
                node -> copy(node, "analyze-jd", null, null, null, null)));
        cases.add(caseOf("duplicate step type", valid, 1,
                node -> copy(
                        node,
                        null,
                        AgentStepType.ANALYZE_JD,
                        null,
                        null,
                        null
                )));
        return cases.stream();
    }

    private static Arguments caseOf(
            String name,
            PlanCandidate source,
            int index,
            UnaryOperator<PlanCandidate.Node> mutation
    ) {
        List<PlanCandidate.Node> nodes = new ArrayList<>(source.nodes());
        nodes.set(index, mutation.apply(nodes.get(index)));
        return Arguments.of(name, new PlanCandidate(source.schemaVersion(), nodes));
    }

    /**
     * null 表示保留原字段；dependencies 例外，显式 null 表示测试 null。
     * 需要保留依赖时由调用方传入原列表。
     */
    private static PlanCandidate.Node copy(
            PlanCandidate.Node source,
            String nodeId,
            AgentStepType stepType,
            String toolName,
            String toolVersion,
            List<String> dependencies
    ) {
        return new PlanCandidate.Node(
                nodeId == null ? source.nodeId() : nodeId,
                stepType == null ? source.stepType() : stepType,
                toolName == null ? source.toolName() : toolName,
                toolVersion == null ? source.toolVersion() : toolVersion,
                dependencies == null ? source.dependsOn() : dependencies
        );
    }

    private static Stream<Arguments> forbiddenCandidateFields() {
        return Stream.of(
                Arguments.of("timeoutMs", 999_999),
                Arguments.of("maxAttempts", 99),
                Arguments.of("modelCallCost", 0),
                Arguments.of("arguments", "A3_PRIVATE_CANARY"),
                Arguments.of("url", "https://A3_PRIVATE_CANARY"),
                Arguments.of("javaClass", "java.lang.Runtime"),
                Arguments.of("beanName", "unsafeBean"),
                Arguments.of("command", "whoami"),
                Arguments.of("budget", "top-level")
        );
    }

    private static List<AgentToolContract> contracts() {
        return List.of(
                AgentToolContracts.JD_ANALYZER,
                AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR,
                AgentToolContracts.GAP_ANALYZER,
                AgentToolContracts.RESUME_DRAFT_GENERATOR,
                AgentToolContracts.STRUCTURE_FACT_CHECKER,
                AgentToolContracts.REPORT_ASSEMBLER,
                AgentToolContracts.EVIDENCE_FACT_CHECKER,
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        );
    }

    private static final class StubTool implements AgentTool<Object, Object> {
        private final AgentToolContract contract;

        private StubTool(AgentToolContract contract) {
            this.contract = contract;
        }

        @Override
        public AgentToolContract contract() {
            return contract;
        }

        @Override
        public Class<Object> inputType() {
            return Object.class;
        }

        @Override
        public Class<Object> outputType() {
            return Object.class;
        }

        @Override
        public Object execute(AgentToolContext context, Object input) {
            return input;
        }
    }
}
