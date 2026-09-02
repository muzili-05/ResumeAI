package com.resumeai.agent.service.runtime.lease;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentPlanStatus;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;

/** 原子认领 Step，并为 A3 节点写入冻结超时对应的租约截止时间。 */
@Service
@RequiredArgsConstructor
public class AgentStepLeaseService {
    private final AgentRunMapper runMapper;
    private final AiJobMapper aiJobMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepMapper stepMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;

    @Transactional
    public AgentStepEntity claim(
            Long aiJobId,
            String aiJobExecutionToken,
            Long runId,
            Long stepId,
            String stepExecutionToken,
            LocalDateTime requestedAt
    ) {
        if (requestedAt == null) {
            throw new IllegalArgumentException("步骤认领时间不能为空");
        }
        if (aiJobExecutionToken == null || aiJobExecutionToken.isBlank()) {
            throw new IllegalArgumentException("外层 Job 执行令牌不能为空");
        }
        AgentRunEntity run = runMapper.findByIdForUpdate(runId);
        if (run == null
                || !AgentRunStatus.RUNNING.name().equals(run.getStatus())
                || !Objects.equals(aiJobId, run.getAiJobId())
                || !Objects.equals(
                aiJobId,
                aiJobMapper.lockActiveClaim(
                        aiJobId,
                        aiJobExecutionToken
                )
        )) {
            return null;
        }
        AgentStepEntity step = stepMapper.findByIdForUpdate(stepId);
        if (step == null
                || !Objects.equals(runId, step.getRunId())
                || !AgentStepStatus.PENDING.name().equals(step.getStatus())) {
            return null;
        }

        // 锁等待时间不能赠送给执行器；所有截止时间都从锁成功之后重新计算。
        LocalDateTime effectiveNow = requireDatabaseNow();
        var stepPolicy = stepPolicyMapper.findByStepIdForUpdate(stepId);
        LocalDateTime runDeadline = null;
        if (AgentRuntimeProperties.isControlledWorkflowVersion(
                run.getWorkflowVersion()
        )) {
            var runPolicy = runPolicyMapper.findByRunIdForUpdate(runId);
            if (runPolicy == null
                    || runPolicy.getDeadlineAt() == null
                    || runPolicy.getStepMaxAttempts() == null
                    || runPolicy.getStepMaxAttempts() <= 0) {
                throw new IllegalStateException(
                        "A3 Run 缺少有效的冻结认领策略，runId=" + runId
                );
            }
            if (!effectiveNow.isBefore(runPolicy.getDeadlineAt())) {
                return null;
            }
            runDeadline = runPolicy.getDeadlineAt();
            AgentStepType stepType = AgentStepType.valueOf(step.getStepType());
            boolean controlStep = stepType == AgentStepType.VALIDATE_GOAL
                    || stepType == AgentStepType.PLAN;
            if ((controlStep
                    && !AgentPlanStatus.PENDING.name().equals(
                    runPolicy.getPlanStatus()
            ))
                    || (!controlStep
                    && !AgentPlanStatus.ACCEPTED.name().equals(
                    runPolicy.getPlanStatus()
            ))) {
                return null;
            }
            if (!controlStep && stepPolicy == null) {
                throw new IllegalStateException(
                        "A3 业务步骤缺少冻结策略，stepId=" + stepId
                );
            }
            var runningSteps = stepMapper.findRunningByRunId(runId);
            if (runningSteps != null && !runningSteps.isEmpty()) {
                // Run 行锁把所有 claim 串行化；同一 Run 始终只允许一个活动 Step。
                return null;
            }
            int maxAttempts = controlStep
                    ? runPolicy.getStepMaxAttempts()
                    : stepPolicy.getMaxAttempts();
            if (step.getAttemptCount() >= maxAttempts) {
                return null;
            }
        }

        if (stepMapper.claim(
                stepId,
                stepExecutionToken,
                effectiveNow
        ) != 1) {
            return null;
        }
        AgentStepEntity claimed = stepMapper.selectById(stepId);
        if (claimed == null
                || !stepExecutionToken.equals(claimed.getExecutionToken())) {
            throw new AgentExecutionSupersededException(
                    "步骤认领结果不可见，stepId=" + stepId
            );
        }
        if (stepPolicy != null) {
            LocalDateTime leaseExpiresAt = effectiveNow.plus(
                    Duration.ofMillis(stepPolicy.getTimeoutMs())
            );
            if (runDeadline != null && runDeadline.isBefore(leaseExpiresAt)) {
                leaseExpiresAt = runDeadline;
            }
            if (stepPolicyMapper.markClaimed(
                    stepId,
                    leaseExpiresAt,
                    effectiveNow
            ) != 1) {
                throw new AgentExecutionSupersededException(
                        "无法冻结步骤租约，stepId=" + stepId
                );
            }
        }
        return claimed;
    }

    private LocalDateTime requireDatabaseNow() {
        LocalDateTime now = stepMapper.currentDatabaseTime();
        if (now == null) {
            throw new IllegalStateException("无法读取数据库权威时钟");
        }
        return now;
    }
}
