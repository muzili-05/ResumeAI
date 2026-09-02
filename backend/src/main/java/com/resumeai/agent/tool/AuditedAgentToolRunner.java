package com.resumeai.agent.tool;

import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.ToolCallStatus;
import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolRunner;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 在持久化预算栅栏内执行白名单工具。
 *
 * <p>顺序固定为：输入校验/哈希 → RUNNING 调用与预算提交 → 独立线程池执行 →
 * 返回内存结果。成功终态只能由复合检查点事务提交。</p>
 */
@Component
public class AuditedAgentToolRunner {
    private final AgentToolRunner toolRunner;
    private final AgentToolCallPersistenceService callPersistence;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final ExecutorService executor;

    public AuditedAgentToolRunner(
            AgentToolRunner toolRunner,
            AgentToolCallPersistenceService callPersistence,
            AgentStepPolicyMapper stepPolicyMapper,
            @Qualifier("agentToolExecutor") ExecutorService executor
    ) {
        this.toolRunner = toolRunner;
        this.callPersistence = callPersistence;
        this.stepPolicyMapper = stepPolicyMapper;
        this.executor = executor;
    }

    public <I, O> AuditedToolResult<O> run(
            AgentRunEntity run,
            AgentStepEntity claimedStep,
            String executionToken,
            AgentTool<I, O> tool,
            AgentToolContext context,
            I input,
            List<Long> inputArtifactIds,
            String resumeContentVersion,
            String jdContentVersion
    ) {
        requireClaimedStep(run, claimedStep, executionToken);
        AgentStepPolicyEntity policy =
                stepPolicyMapper.findByStepId(claimedStep.getId());
        AgentToolContract contract = tool.contract();
        if (!matchesFrozenPolicy(run, claimedStep, policy, contract)) {
            throw new IllegalStateException(
                    "执行工具与已冻结计划节点不一致，stepId=" + claimedStep.getId()
            );
        }

        AgentToolRunner.PreparedInvocation<I, O> prepared = toolRunner.prepare(
                tool,
                context,
                input,
                inputArtifactIds,
                resumeContentVersion,
                jdContentVersion
        );
        AgentToolCallPersistenceService.ToolCallLease lease =
                callPersistence.begin(
                        new AgentToolCallPersistenceService.BeginCommand(
                                run.getId(),
                                claimedStep.getId(),
                                claimedStep.getAttemptCount(),
                                1,
                                executionToken,
                                contract.toolName(),
                                contract.toolVersion(),
                                contract.inputSchema(),
                                contract.outputSchema(),
                                contract.schemaVersion(),
                                prepared.inputHash(),
                                prepared.inputArtifactIds(),
                                policy.getModelCallCost()
                        )
                );
        if (!lease.created()) {
            // 上一次进程可能已经发出过外部请求；不能猜测并重复执行。
            throw new AgentExecutionSupersededException(
                    "工具调用位置已有在途记录，callId=" + lease.callId()
            );
        }

        long startedNanos = System.nanoTime();
        Future<ToolArtifactEnvelope<O>> future;
        try {
            future = executor.submit(() -> toolRunner.execute(prepared));
        } catch (RejectedExecutionException exception) {
            throw failure(
                    lease.callId(),
                    ToolCallStatus.FAILED,
                    "TOOL_EXECUTOR_SATURATED",
                    true,
                    startedNanos,
                    exception
            );
        }

        try {
            long remainingMs = Math.max(
                    1,
                    Duration.between(
                            LocalDateTime.now(),
                            lease.deadlineAt()
                    ).toMillis()
            );
            ToolArtifactEnvelope<O> envelope =
                    future.get(remainingMs, TimeUnit.MILLISECONDS);
            return new AuditedToolResult<>(
                    envelope,
                    lease.callId(),
                    elapsedMs(startedNanos),
                    policy.getModelCallCost() > 0
                            ? "MODEL"
                            : "DETERMINISTIC"
            );
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw failure(
                    lease.callId(),
                    ToolCallStatus.TIMED_OUT,
                    "TOOL_TIMEOUT",
                    true,
                    startedNanos,
                    exception
            );
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(
                    lease.callId(),
                    ToolCallStatus.FAILED,
                    "TOOL_WAIT_INTERRUPTED",
                    true,
                    startedNanos,
                    exception
            );
        } catch (CancellationException exception) {
            throw failure(
                    lease.callId(),
                    ToolCallStatus.FAILED,
                    "TOOL_CANCELLED_DURING_WAIT",
                    true,
                    startedNanos,
                    exception
            );
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause() == null
                    ? exception
                    : exception.getCause();
            boolean retryable = policy.getModelCallCost() > 0
                    && cause instanceof BusinessException businessException
                    && businessException.getErrorCode()
                    == ErrorCode.UPSTREAM_SERVICE_ERROR;
            String code = cause instanceof AgentToolSchemaValidationException
                    ? "TOOL_SCHEMA_INVALID"
                    : retryable
                    ? "TOOL_UPSTREAM_UNAVAILABLE"
                    : "TOOL_EXECUTION_FAILED";
            throw failure(
                    lease.callId(),
                    ToolCallStatus.FAILED,
                    code,
                    retryable,
                    startedNanos,
                    cause
            );
        }
    }

    /**
     * 工具契约必须与 Planner 接受后落库的步骤策略完全一致。
     *
     * <p>不能回查当前运行时策略目录：服务升级后，历史 Run 仍必须按自己的冻结
     * 工具版本和 Schema 恢复执行。持久化层会在预算预占事务中再次加锁校验，
     * 这里负责在准备工具输入前快速失败。</p>
     */
    private boolean matchesFrozenPolicy(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepPolicyEntity policy,
            AgentToolContract contract
    ) {
        return policy != null
                && Objects.equals(run.getId(), policy.getRunId())
                && Objects.equals(step.getId(), policy.getStepId())
                && Objects.equals(policy.getToolName(), contract.toolName())
                && Objects.equals(policy.getToolVersion(), contract.toolVersion())
                && Objects.equals(policy.getInputSchema(), contract.inputSchema())
                && Objects.equals(policy.getOutputSchema(), contract.outputSchema())
                && Objects.equals(policy.getSchemaVersion(), contract.schemaVersion())
                && policy.getModelCallCost() != null
                && policy.getModelCallCost() >= 0;
    }

    private void requireClaimedStep(
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken
    ) {
        if (run == null
                || step == null
                || !Objects.equals(run.getId(), step.getRunId())
                || step.getAttemptCount() == null
                || step.getAttemptCount() <= 0
                || executionToken == null
                || !executionToken.equals(step.getExecutionToken())) {
            throw new AgentExecutionSupersededException(
                    "步骤没有有效的已认领执行令牌"
            );
        }
    }

    private AgentToolExecutionException failure(
            Long callId,
            ToolCallStatus status,
            String code,
            boolean retryable,
            long startedNanos,
            Throwable cause
    ) {
        return new AgentToolExecutionException(
                callId,
                status,
                code,
                retryable,
                elapsedMs(startedNanos),
                cause
        );
    }

    private long elapsedMs(long startedNanos) {
        return Math.max(
                0,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
        );
    }

    public record AuditedToolResult<O>(
            ToolArtifactEnvelope<O> envelope,
            Long toolCallId,
            long latencyMs,
            String resultSource
    ) {
    }
}
