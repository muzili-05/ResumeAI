package com.resumeai.agent.service.planning;

import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepDependencyEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepDependencyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.planning.ExecutionPlan;
import com.resumeai.agent.planning.FailurePolicy;
import com.resumeai.agent.planning.PlannedNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** A3 Run 策略冻结和 PLAN 检查点 companion 数据的事务接口。 */
@Service
@RequiredArgsConstructor
public class AgentPlanningPersistenceService {
    private static final int CONTROL_STEPS = 2;
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Z0-9_]{1,64}");

    private final AgentRunMapper runMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepMapper stepMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final AgentStepDependencyMapper dependencyMapper;

    /**
     * 必须在新 Run、不可变输入和引导步骤的创建事务中冻结执行上限。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunPolicyEntity createRunPolicy(CreateRunPolicyCommand command) {
        requireCreateCommand(command);
        LocalDateTime now = requireDatabaseNow();
        AgentRunPolicyEntity policy = new AgentRunPolicyEntity();
        policy.setRunId(command.runId());
        policy.setPlannerVersion(command.plannerVersion());
        policy.setPolicyVersion(command.policyVersion());
        policy.setToolRegistryHash(command.toolRegistryHash());
        policy.setPlanStatus(AgentPlanStatus.PENDING.name());
        policy.setMaxSteps(command.maxSteps());
        policy.setMaxToolCalls(command.maxToolCalls());
        policy.setUsedToolCalls(0);
        policy.setMaxModelCalls(command.maxModelCalls());
        policy.setUsedModelCalls(0);
        policy.setRunTimeoutMs(command.runTimeoutMs());
        policy.setStepTimeoutMs(command.stepTimeoutMs());
        policy.setStepMaxAttempts(command.stepMaxAttempts());
        policy.setDeadlineAt(now.plusNanos(
                command.runTimeoutMs() * 1_000_000
        ));
        policy.setTraceRevision(0L);
        policy.setCreateTime(now);
        policy.setUpdateTime(now);
        if (runPolicyMapper.insert(policy) != 1) {
            throw new IllegalStateException(
                    "无法冻结 Agent Run 执行策略，runId=" + command.runId()
            );
        }
        return policy;
    }

    /**
     * 在 PLAN Artifact、PLAN Step 成功和 Run checkpoint 所在事务中物化节点策略及依赖。
     *
     * <p>调用前，主检查点应已插入尾部 {@code agent_steps} 并得到真实 stepId。</p>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void materializeAcceptedPlan(AcceptedPlanCommand command) {
        requireAcceptedPlanCommand(command);
        var run = runMapper.findByIdForUpdate(command.runId());
        if (run == null
                || !AgentRunStatus.RUNNING.name().equals(run.getStatus())
                || !Objects.equals(
                        command.workflowVersion(),
                        run.getWorkflowVersion()
                )) {
            throw new AgentExecutionSupersededException(
                    "Run 已停止或工作流版本不一致，runId=" + command.runId()
            );
        }
        AgentRunPolicyEntity policy =
                runPolicyMapper.findByRunIdForUpdate(command.runId());
        if (policy == null
                || !AgentPlanStatus.PENDING.name().equals(policy.getPlanStatus())) {
            throw new AgentExecutionSupersededException(
                    "Run 计划状态已经变化，runId=" + command.runId()
            );
        }
        if (!Objects.equals(
                        command.plannerVersion(),
                        policy.getPlannerVersion()
                )
                || !Objects.equals(
                        command.policyVersion(),
                        policy.getPolicyVersion()
                )
                || !Objects.equals(
                        command.toolRegistryHash(),
                        policy.getToolRegistryHash()
                )
                || !sameBudgetSnapshot(command, policy)) {
            throw new IllegalStateException(
                    "ExecutionPlan 与 Run 冻结策略不一致"
            );
        }
        if (CONTROL_STEPS + command.nodes().size() > policy.getMaxSteps()) {
            throw new IllegalStateException("物化节点数量超过冻结的 maxSteps");
        }

        LocalDateTime now = requireDatabaseNow();
        for (StepPolicyCommand node : command.nodes()) {
            if (node.timeoutMs() > policy.getStepTimeoutMs()
                    || node.maxAttempts() > policy.getStepMaxAttempts()) {
                throw new IllegalStateException(
                        "计划节点超过 Run 冻结的 Step 上限，nodeId="
                                + node.nodeId()
                );
            }
            var step = stepMapper.findByRunAndStepNo(
                    command.runId(),
                    node.stepNo()
            );
            if (step == null
                    || !Objects.equals(node.stepId(), step.getId())
                    || !Objects.equals(
                            node.stepType(),
                            step.getStepType()
                    )
                    || !AgentStepStatus.PENDING.name().equals(
                            step.getStatus()
                    )) {
                throw new IllegalStateException(
                        "物化 Step 与 ExecutionPlan 节点不一致，nodeId="
                                + node.nodeId()
                );
            }
            AgentStepPolicyEntity entity = new AgentStepPolicyEntity();
            entity.setStepId(node.stepId());
            entity.setRunId(command.runId());
            entity.setNodeId(node.nodeId());
            entity.setArtifactType(node.artifactType());
            entity.setToolName(node.toolName());
            entity.setToolVersion(node.toolVersion());
            entity.setInputSchema(node.inputSchema());
            entity.setOutputSchema(node.outputSchema());
            entity.setSchemaVersion(node.schemaVersion());
            entity.setExecutionKind(node.executionKind());
            entity.setTimeoutMs(node.timeoutMs());
            entity.setMaxAttempts(node.maxAttempts());
            entity.setModelCallCost(node.modelCallCost());
            entity.setFailurePolicy(node.failurePolicy());
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            if (stepPolicyMapper.insert(entity) != 1) {
                throw new IllegalStateException(
                        "无法保存计划节点策略，stepId=" + node.stepId()
                );
            }
        }
        for (DependencyCommand edge : command.dependencies()) {
            AgentStepDependencyEntity dependency =
                    new AgentStepDependencyEntity();
            dependency.setRunId(command.runId());
            dependency.setStepId(edge.stepId());
            dependency.setDependsOnStepId(edge.dependsOnStepId());
            dependency.setCreateTime(now);
            if (dependencyMapper.insert(dependency) != 1) {
                throw new IllegalStateException(
                        "无法保存计划依赖，stepId=" + edge.stepId()
                );
            }
        }
        if (runPolicyMapper.markPlanAccepted(
                command.runId(),
                command.planArtifactId(),
                command.planHash(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 计划状态已经变化，runId=" + command.runId()
            );
        }
    }

    /**
     * 将已验证的权威 ExecutionPlan 与刚物化的尾部 Step ID 映射为 companion 数据。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void materializeAcceptedPlan(
            Long runId,
            ExecutionPlan plan,
            Long planArtifactId,
            Map<String, Long> stepIdsByNodeId
    ) {
        requirePositive(runId, "runId");
        if (plan == null || stepIdsByNodeId == null) {
            throw new IllegalArgumentException("ExecutionPlan 与 Step 映射不能为空");
        }
        if (stepIdsByNodeId.size() != plan.nodes().size()
                || !stepIdsByNodeId.keySet().containsAll(
                        plan.nodes().stream().map(PlannedNode::nodeId).toList()
                )) {
            throw new IllegalArgumentException(
                    "ExecutionPlan 节点与物化 Step 映射不完整"
            );
        }
        List<StepPolicyCommand> nodes = plan.nodes().stream()
                .map(node -> new StepPolicyCommand(
                        requireMappedStepId(stepIdsByNodeId, node.nodeId()),
                        node.stepNo(),
                        node.stepType().name(),
                        node.nodeId(),
                        node.artifactType().name(),
                        node.toolName(),
                        node.toolVersion(),
                        node.inputSchema(),
                        node.outputSchema(),
                        node.schemaVersion(),
                        node.modelCallCost() > 0 ? "MODEL" : "DETERMINISTIC",
                        node.timeoutMs(),
                        node.maxAttempts(),
                        node.modelCallCost(),
                        node.failurePolicy().name()
                ))
                .toList();
        List<DependencyCommand> dependencies = plan.nodes().stream()
                .flatMap(node -> node.dependsOn().stream()
                        .map(predecessor -> new DependencyCommand(
                                requireMappedStepId(
                                        stepIdsByNodeId,
                                        node.nodeId()
                                ),
                                requireMappedStepId(
                                        stepIdsByNodeId,
                                        predecessor
                                )
                        )))
                .toList();
        materializeAcceptedPlan(
                new AcceptedPlanCommand(
                        runId,
                        planArtifactId,
                        plan.planHash(),
                        plan.workflowVersion(),
                        plan.plannerVersion(),
                        plan.policyVersion(),
                        plan.toolRegistryHash(),
                        plan.budget().maxSteps(),
                        plan.budget().maxToolCalls(),
                        plan.budget().maxModelCalls(),
                        plan.budget().runTimeoutMs(),
                        plan.budget().stepTimeoutMs(),
                        plan.budget().stepMaxAttempts(),
                        nodes,
                        dependencies
                )
        );
    }

    /**
     * 在 PLAN Step 和 Run 失败所在事务中保存候选计划的安全拒绝码。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rejectPlan(RejectedPlanCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("计划拒绝命令不能为空");
        }
        requirePositive(command.runId(), "runId");
        if (command.planHash() != null) {
            requireHash(command.planHash(), "planHash");
        }
        if (command.rejectionCode() == null
                || !SAFE_CODE.matcher(command.rejectionCode()).matches()) {
            throw new IllegalArgumentException("rejectionCode 不是安全错误码");
        }
        if (runPolicyMapper.markPlanRejected(
                command.runId(),
                command.planHash(),
                command.rejectionCode(),
                requireDatabaseNow()
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 计划状态已经变化，runId=" + command.runId()
            );
        }
    }

    private void requireCreateCommand(CreateRunPolicyCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("Run 策略命令不能为空");
        }
        requirePositive(command.runId(), "runId");
        requireText(command.plannerVersion(), 32, "plannerVersion");
        requireText(command.policyVersion(), 32, "policyVersion");
        requireHash(command.toolRegistryHash(), "toolRegistryHash");
        if (command.maxSteps() <= 0
                || command.maxToolCalls() < 0
                || command.maxModelCalls() < 0
                || command.runTimeoutMs() <= 0
                || command.stepTimeoutMs() <= 0
                || command.stepMaxAttempts() <= 0) {
            throw new IllegalArgumentException("Run 预算不能为负数或空计划");
        }
    }

    private LocalDateTime requireDatabaseNow() {
        LocalDateTime now = stepMapper.currentDatabaseTime();
        if (now == null) {
            throw new IllegalStateException("无法读取数据库权威时钟");
        }
        return now;
    }

    private void requireAcceptedPlanCommand(AcceptedPlanCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("计划物化命令不能为空");
        }
        requirePositive(command.runId(), "runId");
        requirePositive(command.planArtifactId(), "planArtifactId");
        requireHash(command.planHash(), "planHash");
        requireText(command.workflowVersion(), 40, "workflowVersion");
        requireText(command.plannerVersion(), 32, "plannerVersion");
        requireText(command.policyVersion(), 32, "policyVersion");
        requireHash(command.toolRegistryHash(), "toolRegistryHash");
        if (command.maxSteps() <= 0
                || command.maxToolCalls() < 0
                || command.maxModelCalls() < 0
                || command.runTimeoutMs() <= 0
                || command.stepTimeoutMs() <= 0
                || command.stepMaxAttempts() <= 0) {
            throw new IllegalArgumentException("ExecutionPlan 预算格式不正确");
        }
        if (command.nodes() == null || command.nodes().isEmpty()) {
            throw new IllegalArgumentException("计划至少包含一个物化节点");
        }
        if (command.dependencies() == null) {
            throw new IllegalArgumentException("dependencies 不能为空");
        }

        Set<Long> stepIds = new HashSet<>();
        Set<Integer> stepNumbers = new HashSet<>();
        Set<String> nodeIds = new HashSet<>();
        Map<Long, Integer> stepNumbersById = new HashMap<>();
        for (StepPolicyCommand node : command.nodes()) {
            requireStepPolicy(node);
            if (!stepIds.add(node.stepId())
                    || !stepNumbers.add(node.stepNo())
                    || !nodeIds.add(node.nodeId())) {
                throw new IllegalArgumentException("计划节点 ID 不能重复");
            }
            stepNumbersById.put(node.stepId(), node.stepNo());
        }
        Set<String> edges = new HashSet<>();
        for (DependencyCommand edge : command.dependencies()) {
            if (edge == null) {
                throw new IllegalArgumentException("依赖边不能为空");
            }
            requirePositive(edge.stepId(), "dependency.stepId");
            requirePositive(edge.dependsOnStepId(), "dependency.dependsOnStepId");
            if (edge.stepId().equals(edge.dependsOnStepId())
                    || !stepIds.contains(edge.stepId())
                    || !stepIds.contains(edge.dependsOnStepId())
                    || stepNumbersById.get(edge.dependsOnStepId())
                    >= stepNumbersById.get(edge.stepId())
                    || !edges.add(
                            edge.stepId() + ":" + edge.dependsOnStepId()
                    )) {
                throw new IllegalArgumentException("计划依赖边格式不正确");
            }
        }
    }

    private void requireStepPolicy(StepPolicyCommand node) {
        if (node == null) {
            throw new IllegalArgumentException("计划节点不能为空");
        }
        requirePositive(node.stepId(), "node.stepId");
        if (node.stepNo() < 3) {
            throw new IllegalArgumentException("node.stepNo 必须从 3 开始");
        }
        requireText(node.stepType(), 48, "node.stepType");
        requireText(node.nodeId(), 80, "node.nodeId");
        requireText(node.artifactType(), 48, "node.artifactType");
        if (!FailurePolicy.RETRY_THEN_FAIL.name().equals(
                node.failurePolicy()
        )) {
            throw new IllegalArgumentException("node.failurePolicy 不受支持");
        }
        if (node.timeoutMs() <= 0
                || node.maxAttempts() <= 0
                || node.modelCallCost() < 0) {
            throw new IllegalArgumentException("计划节点预算格式不正确");
        }
        boolean completeTool = hasText(node.toolName(), 64)
                && hasText(node.toolVersion(), 32)
                && hasText(node.inputSchema(), 96)
                && hasText(node.outputSchema(), 96)
                && hasText(node.schemaVersion(), 32)
                && hasText(node.executionKind(), 24);
        if (!completeTool) {
            throw new IllegalArgumentException("工具节点契约必须完整");
        }
        String expectedKind = node.modelCallCost() > 0
                ? "MODEL"
                : "DETERMINISTIC";
        if (!expectedKind.equals(node.executionKind())) {
            throw new IllegalArgumentException(
                    "executionKind 与模型调用成本不一致"
            );
        }
    }

    private boolean hasText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    private boolean sameBudgetSnapshot(
            AcceptedPlanCommand command,
            AgentRunPolicyEntity policy
    ) {
        return Objects.equals(command.maxSteps(), policy.getMaxSteps())
                && Objects.equals(
                        command.maxToolCalls(),
                        policy.getMaxToolCalls()
                )
                && Objects.equals(
                        command.maxModelCalls(),
                        policy.getMaxModelCalls()
                )
                && Objects.equals(
                        command.runTimeoutMs(),
                        policy.getRunTimeoutMs()
                )
                && Objects.equals(
                        command.stepTimeoutMs(),
                        policy.getStepTimeoutMs()
                )
                && Objects.equals(
                        command.stepMaxAttempts(),
                        policy.getStepMaxAttempts()
                );
    }

    private Long requireMappedStepId(
            Map<String, Long> stepIdsByNodeId,
            String nodeId
    ) {
        Long stepId = stepIdsByNodeId.get(nodeId);
        requirePositive(stepId, "stepIdsByNodeId[" + nodeId + "]");
        return stepId;
    }

    private void requireHash(String value, String field) {
        if (value == null || !SHA_256.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " 必须为小写 SHA-256");
        }
    }

    private void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " 必须为正数");
        }
    }

    private void requireText(String value, int maxLength, String field) {
        if (!hasText(value, maxLength)) {
            throw new IllegalArgumentException(field + " 格式不正确");
        }
    }

    public record CreateRunPolicyCommand(
            Long runId,
            String plannerVersion,
            String policyVersion,
            String toolRegistryHash,
            int maxSteps,
            int maxToolCalls,
            int maxModelCalls,
            long runTimeoutMs,
            long stepTimeoutMs,
            int stepMaxAttempts
    ) {
    }

    public record AcceptedPlanCommand(
            Long runId,
            Long planArtifactId,
            String planHash,
            String workflowVersion,
            String plannerVersion,
            String policyVersion,
            String toolRegistryHash,
            int maxSteps,
            int maxToolCalls,
            int maxModelCalls,
            long runTimeoutMs,
            long stepTimeoutMs,
            int stepMaxAttempts,
            List<StepPolicyCommand> nodes,
            List<DependencyCommand> dependencies
    ) {
        public AcceptedPlanCommand {
            nodes = nodes == null ? null : List.copyOf(nodes);
            dependencies = dependencies == null
                    ? null
                    : List.copyOf(dependencies);
        }
    }

    public record StepPolicyCommand(
            Long stepId,
            int stepNo,
            String stepType,
            String nodeId,
            String artifactType,
            String toolName,
            String toolVersion,
            String inputSchema,
            String outputSchema,
            String schemaVersion,
            String executionKind,
            long timeoutMs,
            int maxAttempts,
            int modelCallCost,
            String failurePolicy
    ) {
    }

    public record DependencyCommand(
            Long stepId,
            Long dependsOnStepId
    ) {
    }

    public record RejectedPlanCommand(
            Long runId,
            String planHash,
            String rejectionCode
    ) {
    }

}
