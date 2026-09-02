package com.resumeai.agent.service.runtime.recovery;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;

/** 在一个短事务中废弃旧 ToolCall，再释放对应 Step execution token。 */
@Service
@RequiredArgsConstructor
public class AgentLeaseRecoveryService {
    private final AgentRunMapper runMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepMapper stepMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final AgentToolCallPersistenceService toolCallPersistence;
    private final AiJobMapper aiJobMapper;
    private final AgentRuntimeProperties properties;

    /**
     * 调度器恢复入口：先锁 Run，再更新对应 Job，与检查点事务保持同一锁序。
     */
    @Transactional
    public boolean requeueReadyJob(Long runId, LocalDateTime now) {
        var run = runMapper.findByIdForUpdate(runId);
        if (run == null
                || !AgentRunStatus.RUNNING.name().equals(run.getStatus())
                || run.getAiJobId() == null) {
            return false;
        }
        return aiJobMapper.recoverReadyControlledAgentJob(
                run.getId(),
                run.getAiJobId(),
                now
        ) == 1;
    }

    /**
     * 恢复已经抢占 Job、但进程在创建首个 Step 租约前中断的空闲 Run。
     */
    @Transactional
    public boolean requeueStaleIdleJob(
            Long runId,
            LocalDateTime cutoff,
            LocalDateTime now
    ) {
        var run = runMapper.findByIdForUpdate(runId);
        if (run == null
                || (!AgentRunStatus.CREATED.name().equals(run.getStatus())
                && !AgentRunStatus.RUNNING.name().equals(run.getStatus()))
                || run.getAiJobId() == null) {
            return false;
        }
        return aiJobMapper.recoverStaleIdleControlledAgentJob(
                run.getId(),
                run.getAiJobId(),
                cutoff,
                now
        ) == 1;
    }

    @Transactional
    public int recover(
            Long runId,
            Long aiJobId,
            String aiJobExecutionToken,
            LocalDateTime now
    ) {
        var run = runMapper.findByIdForUpdate(runId);
        if (run == null || !AgentRunStatus.RUNNING.name().equals(run.getStatus())) {
            return 0;
        }
        if (!java.util.Objects.equals(aiJobId, run.getAiJobId())
                || aiJobExecutionToken == null
                || aiJobExecutionToken.isBlank()) {
            throw new IllegalArgumentException(
                    "A3 恢复命令与外层 Job 执行代次不一致"
            );
        }
        if (!java.util.Objects.equals(
                aiJobId,
                aiJobMapper.lockActiveClaim(
                        aiJobId,
                        aiJobExecutionToken
                )
        )) {
            throw new AgentExecutionSupersededException(
                    "A3 恢复命令所属 Job 已被新执行器接管"
            );
        }
        var runPolicy = runPolicyMapper.findByRunIdForUpdate(runId);
        if (runPolicy == null
                || runPolicy.getStepMaxAttempts() == null
                || runPolicy.getStepMaxAttempts() <= 0
                || runPolicy.getStepTimeoutMs() == null
                || runPolicy.getStepTimeoutMs() <= 0
                || runPolicy.getDeadlineAt() == null) {
            throw new IllegalStateException("A3 Run 缺少冻结恢复策略");
        }
        int recovered = 0;
        for (AgentStepEntity candidate : stepMapper.findRunningByRunId(runId)) {
            AgentStepEntity step = stepMapper.findByIdForUpdate(candidate.getId());
            if (step == null || step.getExecutionToken() == null) {
                continue;
            }
            var policy = stepPolicyMapper.findByStepId(step.getId());
            LocalDateTime leaseExpiresAt = policy != null
                    ? policy.getLeaseExpiresTime()
                    : controlLeaseExpiresAt(step, runPolicy);
            boolean stale = leaseExpiresAt != null
                    && !leaseExpiresAt.isAfter(now);
            if (!stale) {
                continue;
            }
            if (policy != null) {
                toolCallPersistence.supersedeInRecovery(
                        runId,
                        step.getId(),
                        step.getExecutionToken()
                );
            }
            int maxAttempts = policy == null
                    ? runPolicy.getStepMaxAttempts()
                    : policy.getMaxAttempts();
            if (step.getAttemptCount() >= maxAttempts) {
                failExhaustedLease(
                        aiJobId,
                        aiJobExecutionToken,
                        runId,
                        step,
                        now
                );
                recovered++;
                break;
            }
            if (stepMapper.recoverStaleByToken(
                    runId,
                    step.getId(),
                    step.getExecutionToken(),
                    now
            ) != 1) {
                throw new AgentExecutionSupersededException(
                        "过期步骤租约已经变化，stepId=" + step.getId()
                );
            }
            if (policy != null
                    && stepPolicyMapper.recoverLease(step.getId(), now) != 1) {
                throw new AgentExecutionSupersededException(
                        "过期节点策略已经变化，stepId=" + step.getId()
                );
            }
            recovered++;
        }
        return recovered;
    }

    private LocalDateTime controlLeaseExpiresAt(
            AgentStepEntity step,
            com.resumeai.agent.entity.AgentRunPolicyEntity runPolicy
    ) {
        if (step.getUpdateTime() == null) {
            return null;
        }
        LocalDateTime timeoutAt = step.getUpdateTime().plus(
                Duration.ofMillis(runPolicy.getStepTimeoutMs())
        );
        return runPolicy.getDeadlineAt().isBefore(timeoutAt)
                ? runPolicy.getDeadlineAt()
                : timeoutAt;
    }

    private void failExhaustedLease(
            Long aiJobId,
            String aiJobExecutionToken,
            Long runId,
            AgentStepEntity step,
            LocalDateTime now
    ) {
        String errorCode = "AGENT_STEP_ATTEMPTS_EXHAUSTED";
        String errorMessage = "步骤中断且已耗尽冻结的恢复尝试次数";
        // 先关闭所有调用，再清空 Step token，保证终态 Run 不遗留在途审计。
        toolCallPersistence.cancelInTransaction(runId);
        if (stepMapper.markFailed(
                step.getId(),
                step.getExecutionToken(),
                errorCode,
                errorMessage,
                0,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                "过期步骤终态已经变化，stepId=" + step.getId()
            );
        }
        stepMapper.cancelUnfinished(runId, now);
        stepPolicyMapper.clearLeasesByRun(runId, now);
        if (runMapper.markFailed(
                runId,
                errorCode,
                errorMessage,
                now
        ) != 1
                || aiJobMapper.markFailed(
                aiJobId,
                aiJobExecutionToken,
                errorCode,
                errorMessage,
                0,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法提交耗尽恢复预算的终态，runId=" + runId
            );
        }
    }
}
