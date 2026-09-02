package com.resumeai.agent.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.entity.ToolCallEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.mapper.ToolCallMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.agent.planning.PlanningToolPolicyCatalog;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 为 A3 工具调用提供短事务预算预占和检查点内终态更新。
 *
 * <p>本服务不执行工具。调用方必须在 {@link #begin(BeginCommand)} 提交后于事务外执行，
 * 并在 Agent 检查点或失败事务中调用对应的 {@code MANDATORY} 方法。</p>
 */
@Service
@RequiredArgsConstructor
public class AgentToolCallPersistenceService {
    private static final Pattern EXECUTION_TOKEN =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-"
                    + "[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    private static final int MAX_INPUT_ARTIFACTS = 20;

    private final AgentRunMapper runMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final ToolCallMapper toolCallMapper;
    private final ObjectMapper objectMapper;
    private final PlanningToolPolicyCatalog planningCatalog;

    /**
     * 锁定 Run/Step，验证冻结策略，并把预算预占和 RUNNING 调用记录原子提交。
     */
    @Transactional
    public ToolCallLease begin(BeginCommand command) {
        requireBeginCommand(command);

        AgentRunEntity run = runMapper.findByIdForUpdate(command.runId());
        if (run == null
                || !AgentRunStatus.RUNNING.name().equals(run.getStatus())) {
            throw new AgentExecutionSupersededException(
                    "Run 已停止，不能开始工具调用，runId=" + command.runId()
            );
        }
        Long lockedStepId = toolCallMapper.lockActiveStepLease(
                command.runId(),
                command.stepId(),
                command.attemptNo(),
                command.executionToken()
        );
        if (!command.stepId().equals(lockedStepId)) {
            throw new AgentExecutionSupersededException(
                    "步骤执行令牌已失效，stepId=" + command.stepId()
            );
        }

        AgentStepPolicyEntity stepPolicy =
                stepPolicyMapper.findByStepIdForUpdate(command.stepId());
        requireMatchingPolicy(command, stepPolicy);

        var runPolicy = runPolicyMapper.findByRunIdForUpdate(command.runId());
        ToolCallEntity existing = toolCallMapper.findAttemptForUpdate(
                command.stepId(),
                command.attemptNo(),
                command.callNo()
        );
        LocalDateTime now = requireDatabaseNow();
        if (runPolicy == null
                || !AgentPlanStatus.ACCEPTED.name().equals(
                runPolicy.getPlanStatus()
                )
                || runPolicy.getDeadlineAt() == null
                || runPolicy.getStepTimeoutMs() == null
                || stepPolicy.getTimeoutMs() > runPolicy.getStepTimeoutMs()
                || runPolicy.getStepMaxAttempts() == null
                || stepPolicy.getMaxAttempts()
                > runPolicy.getStepMaxAttempts()
                || stepPolicy.getLeaseExpiresTime() == null
                || !now.isBefore(stepPolicy.getLeaseExpiresTime())
                || !now.isBefore(runPolicy.getDeadlineAt())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "Agent Run 计划尚未通过或执行租约已到"
            );
        }
        if (!Objects.equals(
                runPolicy.getToolRegistryHash(),
                planningCatalog.registryHash()
        )) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "当前工具注册表与冻结计划不一致，拒绝执行"
            );
        }
        if (!command.inputArtifactIds().isEmpty()
                && toolCallMapper.countAllowedInputArtifacts(
                        command.runId(),
                        command.stepId(),
                        command.inputArtifactIds()
                ) != command.inputArtifactIds().size()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "工具输入 Artifact 不属于当前 Run 的允许依赖"
            );
        }
        String requestSummary = requestSummary(command.inputArtifactIds());
        if (existing != null) {
            requireSameExistingCall(
                    command,
                    requestSummary,
                    existing,
                    now
            );
            return new ToolCallLease(
                    existing.getId(),
                    false,
                    existing.getDeadlineAt()
            );
        }

        if (runPolicyMapper.reserveCallBudget(
                command.runId(),
                command.modelCallCost(),
                now
        ) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "工具调用预算已耗尽或计划尚未通过"
            );
        }

        LocalDateTime deadline = earlier(
                runPolicy.getDeadlineAt(),
                stepPolicy.getLeaseExpiresTime()
        );
        ToolCallEntity call = new ToolCallEntity();
        call.setRunId(command.runId());
        call.setStepId(command.stepId());
        call.setAttemptNo(command.attemptNo());
        call.setCallNo(command.callNo());
        call.setExecutionToken(command.executionToken());
        call.setToolName(command.toolName());
        call.setToolVersion(command.toolVersion());
        call.setInputSchema(command.inputSchema());
        call.setOutputSchema(command.outputSchema());
        call.setSchemaVersion(command.schemaVersion());
        call.setStatus(ToolCallStatus.RUNNING.name());
        call.setInputHash(command.inputHash());
        call.setRequestSummaryJson(requestSummary);
        call.setModelCallCost(command.modelCallCost());
        call.setRetryable(false);
        call.setStartedAt(now);
        call.setDeadlineAt(deadline);
        call.setCreateTime(now);
        call.setUpdateTime(now);
        if (toolCallMapper.insert(call) != 1 || call.getId() == null) {
            throw new IllegalStateException(
                    "无法保存工具调用审计记录，stepId=" + command.stepId()
            );
        }
        return new ToolCallLease(call.getId(), true, deadline);
    }

    /**
     * 在 Artifact、Step 和 Run 检查点所在的同一事务中接受成功结果。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeInCheckpoint(SuccessCommand command) {
        requireSuccessCommand(command);
        LocalDateTime now = requireDatabaseNow();
        if (toolCallMapper.markSucceededInCheckpoint(
                command.callId(),
                command.runId(),
                command.stepId(),
                command.executionToken(),
                command.outputHash(),
                command.resultArtifactId(),
                command.resultSource(),
                command.latencyMs(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "工具调用执行令牌已失效，callId=" + command.callId()
            );
        }
        requireRevisionBump(command.runId(), now);
    }

    /**
     * 在重试状态更新或最终 Run 失败所在的同一事务中保存安全失败结论。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void failInExecution(FailureCommand command) {
        requireFailureCommand(command);
        LocalDateTime now = requireDatabaseNow();
        if (toolCallMapper.markFailedInExecution(
                command.callId(),
                command.runId(),
                command.stepId(),
                command.executionToken(),
                command.status().name(),
                command.errorCode(),
                command.retryable(),
                command.latencyMs(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "工具调用执行令牌已失效，callId=" + command.callId()
            );
        }
        requireRevisionBump(command.runId(), now);
    }

    /**
     * 工具已经返回、但检查点提交本身失败时，和 Step/Run/Job 失败终态一起
     * 收敛仍在 RUNNING 的调用，避免终态 Run 留下永久在途审计记录。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int failRunningAtCheckpoint(
            Long runId,
            Long stepId,
            String executionToken,
            long latencyMs
    ) {
        requirePositive(runId, "runId");
        requirePositive(stepId, "stepId");
        requireExecutionToken(executionToken);
        if (latencyMs < 0) {
            throw new IllegalArgumentException("latencyMs 不能为负数");
        }
        LocalDateTime now = requireDatabaseNow();
        int changed = toolCallMapper.failRunningAtCheckpoint(
                runId,
                stepId,
                executionToken,
                latencyMs,
                now
        );
        if (changed > 0) {
            requireRevisionBump(runId, now);
        }
        return changed;
    }

    /**
     * 与 Step 过期租约恢复在同一事务中废弃旧调用。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int supersedeInRecovery(
            Long runId,
            Long stepId,
            String executionToken
    ) {
        requirePositive(runId, "runId");
        requirePositive(stepId, "stepId");
        requireExecutionToken(executionToken);
        LocalDateTime now = requireDatabaseNow();
        int changed = toolCallMapper.supersedeRunning(
                runId,
                stepId,
                executionToken,
                now
        );
        if (changed > 0) {
            requireRevisionBump(runId, now);
        }
        return changed;
    }

    /**
     * 与 Run、Step 和 AI Job 取消在同一事务中终止所有在途调用。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancelInTransaction(Long runId) {
        requirePositive(runId, "runId");
        LocalDateTime now = requireDatabaseNow();
        int changed = toolCallMapper.cancelRunningByRun(runId, now);
        if (changed > 0) {
            requireRevisionBump(runId, now);
        }
        return changed;
    }

    private void requireMatchingPolicy(
            BeginCommand command,
            AgentStepPolicyEntity policy
    ) {
        if (policy == null
                || !command.runId().equals(policy.getRunId())
                || !Objects.equals(command.toolName(), policy.getToolName())
                || !Objects.equals(command.toolVersion(), policy.getToolVersion())
                || !Objects.equals(command.inputSchema(), policy.getInputSchema())
                || !Objects.equals(command.outputSchema(), policy.getOutputSchema())
                || !Objects.equals(command.schemaVersion(), policy.getSchemaVersion())
                || policy.getMaxAttempts() == null
                || command.attemptNo() > policy.getMaxAttempts()
                || policy.getModelCallCost() == null
                || command.modelCallCost() != policy.getModelCallCost()
                || !expectedExecutionKind(command.modelCallCost()).equals(
                        policy.getExecutionKind()
                )
                || policy.getTimeoutMs() == null
                || policy.getTimeoutMs() <= 0) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "工具调用不符合已冻结的计划节点策略"
            );
        }
    }

    private void requireSameExistingCall(
            BeginCommand command,
            String requestSummary,
            ToolCallEntity existing,
            LocalDateTime now
    ) {
        if (!ToolCallStatus.RUNNING.name().equals(existing.getStatus())
                || !command.runId().equals(existing.getRunId())
                || !command.executionToken().equals(existing.getExecutionToken())
                || !command.toolName().equals(existing.getToolName())
                || !command.toolVersion().equals(existing.getToolVersion())
                || !command.inputSchema().equals(existing.getInputSchema())
                || !command.outputSchema().equals(existing.getOutputSchema())
                || !command.schemaVersion().equals(existing.getSchemaVersion())
                || !command.inputHash().equals(existing.getInputHash())
                || !requestSummary.equals(existing.getRequestSummaryJson())
                || command.modelCallCost() != existing.getModelCallCost()
                || existing.getDeadlineAt() == null
                || !now.isBefore(existing.getDeadlineAt())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "同一工具调用位置已存在不同的审计记录"
            );
        }
    }

    private String expectedExecutionKind(int modelCallCost) {
        return modelCallCost > 0 ? "MODEL" : "DETERMINISTIC";
    }

    private void requireRevisionBump(Long runId, LocalDateTime now) {
        if (runPolicyMapper.bumpTraceRevision(runId, now) != 1) {
            throw new IllegalStateException(
                    "无法推进执行轨迹版本，runId=" + runId
            );
        }
    }

    private LocalDateTime requireDatabaseNow() {
        LocalDateTime now = toolCallMapper.currentDatabaseTime();
        if (now == null) {
            throw new IllegalStateException("无法读取数据库权威时钟");
        }
        return now;
    }

    private String requestSummary(List<Long> inputArtifactIds) {
        LinkedHashMap<String, Object> summary = new LinkedHashMap<>();
        summary.put("inputArtifactIds", inputArtifactIds);
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法编码安全工具调用摘要", exception);
        }
    }

    private LocalDateTime earlier(LocalDateTime first, LocalDateTime second) {
        return first.isBefore(second) ? first : second;
    }

    private void requireBeginCommand(BeginCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("工具调用命令不能为空");
        }
        requirePositive(command.runId(), "runId");
        requirePositive(command.stepId(), "stepId");
        if (command.attemptNo() <= 0 || command.callNo() <= 0) {
            throw new IllegalArgumentException("attemptNo/callNo 必须为正数");
        }
        requireExecutionToken(command.executionToken());
        requireText(command.toolName(), 64, "toolName");
        requireText(command.toolVersion(), 32, "toolVersion");
        requireText(command.inputSchema(), 96, "inputSchema");
        requireText(command.outputSchema(), 96, "outputSchema");
        requireText(command.schemaVersion(), 32, "schemaVersion");
        if (command.inputHash() == null
                || !SHA_256.matcher(command.inputHash()).matches()) {
            throw new IllegalArgumentException("inputHash 必须为小写 SHA-256");
        }
        if (command.modelCallCost() < 0) {
            throw new IllegalArgumentException("modelCallCost 不能为负数");
        }
        if (command.inputArtifactIds() == null
                || command.inputArtifactIds().size() > MAX_INPUT_ARTIFACTS
                || command.inputArtifactIds().stream().anyMatch(
                value -> value == null || value <= 0
        )
                || command.inputArtifactIds().stream().distinct().count()
                != command.inputArtifactIds().size()) {
            throw new IllegalArgumentException("inputArtifactIds 格式不正确");
        }
    }

    private void requireSuccessCommand(SuccessCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("工具成功命令不能为空");
        }
        requirePositive(command.callId(), "callId");
        requirePositive(command.runId(), "runId");
        requirePositive(command.stepId(), "stepId");
        requirePositive(command.resultArtifactId(), "resultArtifactId");
        requireExecutionToken(command.executionToken());
        if (command.outputHash() == null
                || !SHA_256.matcher(command.outputHash()).matches()) {
            throw new IllegalArgumentException("outputHash 必须为小写 SHA-256");
        }
        if (command.resultSource() != null) {
            requireText(command.resultSource(), 24, "resultSource");
        }
        if (command.latencyMs() < 0) {
            throw new IllegalArgumentException("latencyMs 不能为负数");
        }
    }

    private void requireFailureCommand(FailureCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("工具失败命令不能为空");
        }
        requirePositive(command.callId(), "callId");
        requirePositive(command.runId(), "runId");
        requirePositive(command.stepId(), "stepId");
        requireExecutionToken(command.executionToken());
        if (command.status() != ToolCallStatus.FAILED
                && command.status() != ToolCallStatus.TIMED_OUT
                && command.status() != ToolCallStatus.REJECTED) {
            throw new IllegalArgumentException("工具失败终态不正确");
        }
        if (command.errorCode() == null
                || !SAFE_CODE.matcher(command.errorCode()).matches()) {
            throw new IllegalArgumentException("errorCode 不是安全错误码");
        }
        if (command.latencyMs() < 0) {
            throw new IllegalArgumentException("latencyMs 不能为负数");
        }
    }

    private void requireExecutionToken(String value) {
        if (value == null || !EXECUTION_TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException("executionToken 格式不正确");
        }
    }

    private void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " 必须为正数");
        }
    }

    private void requireText(String value, int maxLength, String field) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(field + " 格式不正确");
        }
    }

    public record BeginCommand(
            Long runId,
            Long stepId,
            int attemptNo,
            int callNo,
            String executionToken,
            String toolName,
            String toolVersion,
            String inputSchema,
            String outputSchema,
            String schemaVersion,
            String inputHash,
            List<Long> inputArtifactIds,
            int modelCallCost
    ) {
        public BeginCommand {
            inputArtifactIds = inputArtifactIds == null
                    ? null
                    : List.copyOf(inputArtifactIds);
        }
    }

    public record ToolCallLease(
            Long callId,
            boolean created,
            LocalDateTime deadlineAt
    ) {
    }

    public record SuccessCommand(
            Long callId,
            Long runId,
            Long stepId,
            String executionToken,
            String outputHash,
            Long resultArtifactId,
            String resultSource,
            long latencyMs
    ) {
    }

    public record FailureCommand(
            Long callId,
            Long runId,
            Long stepId,
            String executionToken,
            ToolCallStatus status,
            String errorCode,
            boolean retryable,
            long latencyMs
    ) {
    }
}
