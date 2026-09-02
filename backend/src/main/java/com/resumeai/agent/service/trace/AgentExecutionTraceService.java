package com.resumeai.agent.service.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.dto.AgentExecutionTraceResponse;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepDependencyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.entity.ToolCallEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepDependencyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.mapper.ToolCallMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** 将 A3 companion 表投影成不会泄露原始内容或执行令牌的 owner-scoped Trace。 */
@Service
@RequiredArgsConstructor
public class AgentExecutionTraceService {
    private static final int MAX_INPUT_ARTIFACTS = 20;
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> TOOL_CALL_STATUSES = Set.of(
            ToolCallStatus.RUNNING.name(),
            ToolCallStatus.SUCCEEDED.name(),
            ToolCallStatus.FAILED.name(),
            ToolCallStatus.TIMED_OUT.name(),
            ToolCallStatus.SUPERSEDED.name(),
            ToolCallStatus.CANCELLED.name(),
            ToolCallStatus.REJECTED.name()
    );

    private final AgentRunMapper runMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepMapper stepMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final AgentStepDependencyMapper dependencyMapper;
    private final ToolCallMapper toolCallMapper;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public AgentExecutionTraceResponse trace(Long runId, String username) {
        if (runId == null || runId <= 0) {
            throw new IllegalArgumentException("runId 必须为正数");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username 不能为空");
        }
        var run = runMapper.findOwned(runId, username);
        if (run == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Agent Run 不存在"
            );
        }

        AgentRunPolicyEntity runPolicy = runPolicyMapper.findByRunId(runId);
        if (runPolicy == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "该 Run 尚未建立 A3 执行策略"
            );
        }
        validateRunPolicy(runId, runPolicy);
        List<AgentStepEntity> steps = stepMapper.findByRunId(runId);
        List<AgentStepPolicyEntity> policies =
                stepPolicyMapper.findByRunId(runId);
        List<AgentStepDependencyEntity> dependencies =
                dependencyMapper.findByRunId(runId);
        List<ToolCallEntity> calls = toolCallMapper.findByRunId(runId);

        Map<Long, AgentStepEntity> stepsById = indexSteps(runId, steps);
        Map<Long, AgentStepPolicyEntity> policiesByStep =
                indexPolicies(runId, policies, stepsById);
        Map<Long, List<String>> dependencyNodeIds = dependencyNodeIds(
                runId,
                dependencies,
                policiesByStep
        );

        List<AgentExecutionTraceResponse.PlanNodeTrace> nodeTrace =
                policies.stream()
                        .sorted(Comparator.comparingInt(
                                policy -> requireStep(
                                        runId,
                                        policy.getStepId(),
                                        stepsById
                                ).getStepNo()
                        ))
                        .map(policy -> toNode(
                                policy,
                                requireStep(
                                        runId,
                                        policy.getStepId(),
                                        stepsById
                                ),
                                dependencyNodeIds.getOrDefault(
                                        policy.getStepId(),
                                        List.of()
                                )
                        ))
                        .toList();
        List<AgentExecutionTraceResponse.ToolCallTrace> callTrace =
                calls.stream()
                        .map(call -> toCall(
                                runId,
                                call,
                                stepsById,
                                policiesByStep
                        ))
                        .toList();

        return new AgentExecutionTraceResponse(
                run.getId(),
                run.getWorkflowVersion(),
                safeLong(runPolicy.getTraceRevision()),
                new AgentExecutionTraceResponse.PlanTrace(
                        runPolicy.getPlanArtifactId(),
                        runPolicy.getPlanHash(),
                        runPolicy.getPlannerVersion(),
                        runPolicy.getPolicyVersion(),
                        runPolicy.getPlanStatus(),
                        runPolicy.getRejectionCode(),
                        nodeTrace
                ),
                new AgentExecutionTraceResponse.BudgetTrace(
                        safeInt(runPolicy.getMaxSteps()),
                        safeInt(runPolicy.getMaxToolCalls()),
                        safeInt(runPolicy.getUsedToolCalls()),
                        safeInt(runPolicy.getMaxModelCalls()),
                        safeInt(runPolicy.getUsedModelCalls()),
                        safeLong(runPolicy.getRunTimeoutMs()),
                        safeLong(runPolicy.getStepTimeoutMs()),
                        safeInt(runPolicy.getStepMaxAttempts()),
                        runPolicy.getDeadlineAt()
                ),
                callTrace
        );
    }

    private Map<Long, AgentStepEntity> indexSteps(
            Long runId,
            List<AgentStepEntity> steps
    ) {
        Map<Long, AgentStepEntity> result = new HashMap<>();
        for (AgentStepEntity step : steps) {
            if (step == null
                    || step.getId() == null
                    || !runId.equals(step.getRunId())
                    || result.put(step.getId(), step) != null) {
                throw corruptTrace(runId, "Step 归属或唯一性不正确");
            }
        }
        return result;
    }

    private Map<Long, AgentStepPolicyEntity> indexPolicies(
            Long runId,
            List<AgentStepPolicyEntity> policies,
            Map<Long, AgentStepEntity> stepsById
    ) {
        Map<Long, AgentStepPolicyEntity> result = new HashMap<>();
        for (AgentStepPolicyEntity policy : policies) {
            if (policy == null
                    || policy.getStepId() == null
                    || !runId.equals(policy.getRunId())
                    || !stepsById.containsKey(policy.getStepId())
                    || result.put(policy.getStepId(), policy) != null) {
                throw corruptTrace(runId, "Step Policy 归属或唯一性不正确");
            }
        }
        return result;
    }

    private Map<Long, List<String>> dependencyNodeIds(
            Long runId,
            List<AgentStepDependencyEntity> dependencies,
            Map<Long, AgentStepPolicyEntity> policies
    ) {
        Map<Long, LinkedHashSet<String>> mutable = new HashMap<>();
        for (AgentStepDependencyEntity dependency : dependencies) {
            if (dependency == null || !runId.equals(dependency.getRunId())) {
                throw corruptTrace(runId, "依赖边不属于当前 Run");
            }
            AgentStepPolicyEntity target =
                    policies.get(dependency.getStepId());
            AgentStepPolicyEntity predecessor =
                    policies.get(dependency.getDependsOnStepId());
            if (target == null || predecessor == null) {
                throw corruptTrace(runId, "依赖边引用了未知计划节点");
            }
            mutable.computeIfAbsent(
                    target.getStepId(),
                    ignored -> new LinkedHashSet<>()
            ).add(predecessor.getNodeId());
        }
        Map<Long, List<String>> result = new HashMap<>();
        mutable.forEach((stepId, nodeIds) ->
                result.put(stepId, List.copyOf(nodeIds))
        );
        return result;
    }

    private AgentExecutionTraceResponse.PlanNodeTrace toNode(
            AgentStepPolicyEntity policy,
            AgentStepEntity step,
            List<String> dependsOn
    ) {
        return new AgentExecutionTraceResponse.PlanNodeTrace(
                policy.getNodeId(),
                policy.getStepId(),
                safeInt(step.getStepNo()),
                step.getStepType(),
                policy.getArtifactType(),
                policy.getToolName(),
                policy.getToolVersion(),
                policy.getInputSchema(),
                policy.getOutputSchema(),
                policy.getSchemaVersion(),
                dependsOn,
                safeLong(policy.getTimeoutMs()),
                safeInt(policy.getMaxAttempts()),
                safeInt(policy.getModelCallCost()),
                policy.getFailurePolicy()
        );
    }

    private AgentExecutionTraceResponse.ToolCallTrace toCall(
            Long runId,
            ToolCallEntity call,
            Map<Long, AgentStepEntity> steps,
            Map<Long, AgentStepPolicyEntity> policies
    ) {
        if (call == null
                || call.getId() == null
                || call.getId() <= 0
                || call.getStepId() == null
                || !runId.equals(call.getRunId())) {
            throw corruptTrace(runId, "Tool Call 归属不正确");
        }
        AgentStepEntity step = requireStep(runId, call.getStepId(), steps);
        AgentStepPolicyEntity policy =
                requirePolicy(runId, call.getStepId(), policies);
        if (!Objects.equals(call.getStepId(), policy.getStepId())
                || !Objects.equals(call.getToolName(), policy.getToolName())
                || !Objects.equals(
                        call.getToolVersion(),
                        policy.getToolVersion()
                )
                || !Objects.equals(
                        call.getInputSchema(),
                        policy.getInputSchema()
                )
                || !Objects.equals(
                        call.getOutputSchema(),
                        policy.getOutputSchema()
                )
                || !Objects.equals(
                        call.getSchemaVersion(),
                        policy.getSchemaVersion()
                )
                || !Objects.equals(
                        call.getModelCallCost(),
                        policy.getModelCallCost()
                )
                || call.getAttemptNo() == null
                || call.getAttemptNo() <= 0
                || call.getCallNo() == null
                || call.getCallNo() <= 0
                || call.getStatus() == null
                || !TOOL_CALL_STATUSES.contains(call.getStatus())
                || call.getInputHash() == null
                || !SHA_256.matcher(call.getInputHash()).matches()) {
            throw corruptTrace(runId, "Tool Call 与冻结节点契约不一致");
        }
        return new AgentExecutionTraceResponse.ToolCallTrace(
                call.getId(),
                call.getStepId(),
                safeInt(step.getStepNo()),
                step.getStepType(),
                policy.getNodeId(),
                safeInt(call.getAttemptNo()),
                safeInt(call.getCallNo()),
                call.getToolName(),
                call.getToolVersion(),
                call.getInputSchema(),
                call.getOutputSchema(),
                call.getSchemaVersion(),
                call.getStatus(),
                call.getInputHash(),
                call.getOutputHash(),
                readInputArtifactIds(runId, call),
                call.getResultArtifactId(),
                safeInt(call.getModelCallCost()),
                call.getResultSource(),
                call.getLatencyMs(),
                call.getErrorCode(),
                Boolean.TRUE.equals(call.getRetryable()),
                call.getStartedAt(),
                call.getDeadlineAt(),
                call.getFinishedAt()
        );
    }

    private List<Long> readInputArtifactIds(
            Long runId,
            ToolCallEntity call
    ) {
        try {
            JsonNode root = objectMapper.readTree(call.getRequestSummaryJson());
            JsonNode ids = root == null ? null : root.get("inputArtifactIds");
            if (root == null
                    || !root.isObject()
                    || root.size() != 1
                    || ids == null
                    || !ids.isArray()
                    || ids.size() > MAX_INPUT_ARTIFACTS) {
                throw corruptTrace(runId, "工具调用安全摘要格式不正确");
            }
            List<Long> result = new ArrayList<>();
            for (JsonNode id : ids) {
                if (!id.isIntegralNumber()
                        || !id.canConvertToLong()
                        || id.longValue() <= 0
                        || result.contains(id.longValue())) {
                    throw corruptTrace(runId, "输入 Artifact ID 格式不正确");
                }
                result.add(id.longValue());
            }
            return List.copyOf(result);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw corruptTrace(runId, "无法读取工具调用安全摘要");
        }
    }

    private AgentStepEntity requireStep(
            Long runId,
            Long stepId,
            Map<Long, AgentStepEntity> steps
    ) {
        if (stepId == null || stepId <= 0) {
            throw corruptTrace(runId, "执行轨迹引用了无效 Step");
        }
        AgentStepEntity step = steps.get(stepId);
        if (step == null) {
            throw corruptTrace(runId, "执行轨迹引用了未知 Step");
        }
        return step;
    }

    private AgentStepPolicyEntity requirePolicy(
            Long runId,
            Long stepId,
            Map<Long, AgentStepPolicyEntity> policies
    ) {
        AgentStepPolicyEntity policy = policies.get(stepId);
        if (policy == null) {
            throw corruptTrace(runId, "工具调用缺少冻结策略");
        }
        return policy;
    }

    private void validateRunPolicy(
            Long runId,
            AgentRunPolicyEntity policy
    ) {
        boolean accepted = AgentPlanStatus.ACCEPTED.name().equals(
                policy.getPlanStatus()
        );
        boolean rejected = AgentPlanStatus.REJECTED.name().equals(
                policy.getPlanStatus()
        );
        boolean pending = AgentPlanStatus.PENDING.name().equals(
                policy.getPlanStatus()
        );
        boolean invalidBudget = policy.getMaxSteps() == null
                || policy.getMaxSteps() <= 0
                || policy.getMaxSteps() > 64
                || policy.getMaxToolCalls() == null
                || policy.getMaxToolCalls() < 0
                || policy.getMaxToolCalls() > 128
                || policy.getUsedToolCalls() == null
                || policy.getUsedToolCalls() < 0
                || policy.getUsedToolCalls() > policy.getMaxToolCalls()
                || policy.getMaxModelCalls() == null
                || policy.getMaxModelCalls() < 0
                || policy.getMaxModelCalls() > 32
                || policy.getUsedModelCalls() == null
                || policy.getUsedModelCalls() < 0
                || policy.getUsedModelCalls() > policy.getMaxModelCalls()
                || policy.getRunTimeoutMs() == null
                || policy.getRunTimeoutMs() <= 0
                || policy.getRunTimeoutMs() > 86_400_000
                || policy.getStepTimeoutMs() == null
                || policy.getStepTimeoutMs() <= 0
                || policy.getStepTimeoutMs() > 300_000
                || policy.getStepMaxAttempts() == null
                || policy.getStepMaxAttempts() <= 0
                || policy.getStepMaxAttempts() > 8;
        boolean invalidState = accepted
                && (policy.getPlanArtifactId() == null
                || !validHash(policy.getPlanHash())
                || policy.getRejectionCode() != null)
                || rejected
                && (policy.getPlanArtifactId() != null
                || policy.getRejectionCode() == null
                || policy.getRejectionCode().isBlank())
                || pending
                && (policy.getPlanArtifactId() != null
                || policy.getPlanHash() != null
                || policy.getRejectionCode() != null);
        if (!runId.equals(policy.getRunId())
                || (!accepted && !rejected && !pending)
                || invalidBudget
                || invalidState
                || policy.getDeadlineAt() == null
                || policy.getTraceRevision() == null
                || policy.getTraceRevision() < 0) {
            throw corruptTrace(runId, "Run Policy 状态不完整");
        }
    }

    private boolean validHash(String value) {
        return value != null && SHA_256.matcher(value).matches();
    }

    private BusinessException corruptTrace(Long runId, String detail) {
        return new BusinessException(
                ErrorCode.RESOURCE_STATE_CONFLICT,
                "Agent 执行轨迹不完整，runId=" + runId + "，" + detail
        );
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : value;
    }

    private long safeLong(Long value) {
        return value == null ? 0L : value;
    }
}
