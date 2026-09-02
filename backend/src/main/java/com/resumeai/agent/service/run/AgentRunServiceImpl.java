package com.resumeai.agent.service.run;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.dto.AgentArtifactResponse;
import com.resumeai.agent.dto.AgentRunDetailResponse;
import com.resumeai.agent.dto.AgentStepResponse;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.planning.PlanningToolPolicyCatalog;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 使用 MySQL 持久化 Run、Step 和 Artifact 的应用服务。
 */
@Service
@RequiredArgsConstructor
public class AgentRunServiceImpl implements AgentRunService {
    private final AgentRunMapper runMapper;
    private final AgentStepMapper stepMapper;
    private final AgentArtifactMapper artifactMapper;
    private final AiJobMapper aiJobMapper;
    private final FixedAgentWorkflowDefinition workflow;
    private final AgentRuntimeProperties properties;
    private final AgentArtifactCodec artifactCodec;
    private final AgentRunInputService runInputService;
    private final AgentPlanningPersistenceService planningPersistence;
    private final PlanningToolPolicyCatalog planningCatalog;
    private final AgentToolCallPersistenceService toolCallPersistence;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final HumanConfirmationPersistenceService humanConfirmationPersistence;

    @Override
    @Transactional
    public AgentRunEntity ensureCreated(AiJobEntity job) {
        return ensureCreated(job, null);
    }

    @Override
    @Transactional
    public AgentRunEntity ensureCreated(
            AiJobEntity job,
            String expectedResumeContentVersion
    ) {
        AgentRunEntity existing = runMapper.findByAiJobId(job.getId());
        if (existing != null) {
            return existing;
        }

        LocalDateTime now = LocalDateTime.now();
        AgentRunEntity run = new AgentRunEntity();
        run.setAiJobId(job.getId());
        run.setOwnerUsername(job.getOwnerUsername());
        run.setResumeId(job.getResumeId());
        run.setResumeVersionTime(job.getResumeVersionTime());
        run.setGoalType(job.getJobType());
        run.setGoalText(safeGoalSummary(job));
        String workflowVersion = properties.getWorkflowVersion();
        run.setWorkflowVersion(workflowVersion);
        run.setStatus(AgentRunStatus.CREATED.name());
        run.setCheckpointStepNo(0);
        run.setTotalSteps(workflow.totalSteps(workflowVersion));
        run.setDispatchVersion(0);
        run.setVersion(0);
        run.setCreateTime(now);
        run.setUpdateTime(now);
        runMapper.insert(run);
        runInputService.create(
                job,
                run.getId(),
                now,
                expectedResumeContentVersion
        );

        for (var definition : workflow.bootstrapSteps(workflowVersion)) {
            AgentStepEntity step = new AgentStepEntity();
            step.setRunId(run.getId());
            step.setStepNo(definition.stepNo());
            step.setStepType(definition.stepType().name());
            step.setStatus(AgentStepStatus.PENDING.name());
            step.setInputSummary(definition.inputSummary());
            step.setAttemptCount(0);
            step.setCreateTime(now);
            step.setUpdateTime(now);
            stepMapper.insert(step);
        }
        if (workflow.isControlled(workflowVersion)) {
            planningPersistence.createRunPolicy(
                    new AgentPlanningPersistenceService.CreateRunPolicyCommand(
                            run.getId(),
                            properties.getPlannerVersion(),
                            properties.getPolicyVersion(),
                            planningCatalog.registryHash(),
                            properties.getMaxSteps(),
                            properties.getMaxToolCalls(),
                            properties.getMaxModelCalls(),
                            properties.getRunTimeoutMs(),
                            properties.getStepTimeoutMs(),
                            properties.getStepMaxAttempts()
                    )
            );
        }
        return run;
    }

    @Override
    @Transactional(readOnly = true)
    public Long findRunIdByAiJobId(Long aiJobId) {
        AgentRunEntity run = runMapper.findByAiJobId(aiJobId);
        return run == null ? null : run.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public AgentRunDetailResponse detail(Long runId, String username) {
        return toDetail(requireOwned(runId, username));
    }

    @Override
    @Transactional(readOnly = true)
    public AgentArtifactResponse artifact(Long runId, Long artifactId, String username) {
        AgentArtifactEntity artifact = artifactMapper.findOwned(runId, artifactId, username);
        if (artifact == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Agent 产物不存在");
        }
        return new AgentArtifactResponse(
                artifact.getId(),
                artifact.getRunId(),
                artifact.getProducerStepId(),
                artifact.getArtifactType(),
                artifact.getArtifactVersion(),
                artifactCodec.readVerified(artifact),
                artifact.getContentHash(),
                artifact.getCreateTime()
        );
    }

    @Override
    @Transactional
    public AgentRunDetailResponse cancel(Long runId, String username) {
        AgentRunEntity current = requireOwned(runId, username);
        AgentRunStatus status = AgentRunStatus.valueOf(current.getStatus());
        if (status == AgentRunStatus.CANCELLED) {
            return toDetail(current);
        }
        if (status == AgentRunStatus.SUCCEEDED || status == AgentRunStatus.FAILED) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "已结束的 Agent Run 不能取消"
            );
        }

        LocalDateTime now = LocalDateTime.now();
        if (runMapper.cancelOwned(runId, username, now) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "Agent Run 状态已经变化，请刷新后重试"
            );
        }
        toolCallPersistence.cancelInTransaction(runId);
        humanConfirmationPersistence.cancelPending(runId, now);
        stepMapper.cancelUnfinished(runId, now);
        stepPolicyMapper.clearLeasesByRun(runId, now);
        if (aiJobMapper.markCancelled(current.getAiJobId(), now) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "AI 任务状态已经变化，请刷新后重试"
            );
        }
        return toDetail(requireOwned(runId, username));
    }

    @Override
    @Transactional
    public AgentRunEntity resetFailedByJob(Long aiJobId) {
        AgentRunEntity found = runMapper.findByAiJobId(aiJobId);
        if (found == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Agent Run 不存在");
        }
        AgentRunEntity locked = runMapper.findByIdForUpdate(found.getId());
        if (locked == null || !AgentRunStatus.FAILED.name().equals(locked.getStatus())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "Agent Run 当前不能重试"
            );
        }
        if (workflow.isControlled(locked.getWorkflowVersion())) {
            requireControlledRetryBudget(locked);
        }
        LocalDateTime now = LocalDateTime.now();
        if (stepMapper.resetFailed(locked.getId(), now) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "没有唯一的失败步骤可恢复"
            );
        }
        if (runMapper.resetFailedByJob(aiJobId, now) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "Agent Run 状态已经变化，请刷新后重试"
            );
        }
        AgentRunEntity reset = runMapper.findByAiJobId(aiJobId);
        if (reset == null
                || !AgentRunStatus.RUNNING.name().equals(reset.getStatus())
                || reset.getDispatchVersion() == null
                || reset.getVersion() == null) {
            throw new IllegalStateException("重试后的 Agent Run 状态不可见");
        }
        return reset;
    }

    private void requireControlledRetryBudget(AgentRunEntity run) {
        AgentStepEntity failed = stepMapper.findFailedByRunId(run.getId());
        var stepPolicy = failed == null
                ? null
                : stepPolicyMapper.findByStepId(failed.getId());
        var runPolicy = runPolicyMapper.findByRunIdForUpdate(run.getId());
        LocalDateTime now = LocalDateTime.now();
        if (failed == null
                || stepPolicy == null
                || runPolicy == null
                || failed.getAttemptCount() == null
                || failed.getAttemptCount() >= stepPolicy.getMaxAttempts()
                || runPolicy.getDeadlineAt() == null
                || !now.isBefore(runPolicy.getDeadlineAt())
                || runPolicy.getUsedToolCalls() >= runPolicy.getMaxToolCalls()
                || runPolicy.getUsedModelCalls()
                + stepPolicy.getModelCallCost()
                > runPolicy.getMaxModelCalls()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "该 Agent Run 已耗尽冻结的尝试、调用或期限预算"
            );
        }
    }

    private AgentRunEntity requireOwned(Long runId, String username) {
        AgentRunEntity run = runMapper.findOwned(runId, username);
        if (run == null) {
            // 对外统一返回 404，避免泄露其他用户是否拥有该 Run。
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Agent Run 不存在");
        }
        return run;
    }

    private AgentRunDetailResponse toDetail(AgentRunEntity run) {
        var steps = stepMapper.findByRunId(run.getId()).stream()
                .map(step -> new AgentStepResponse(
                        step.getId(),
                        step.getStepNo(),
                        step.getStepType(),
                        step.getStatus(),
                        step.getInputSummary(),
                        step.getOutputSummary(),
                        step.getOutputArtifactId(),
                        step.getAttemptCount() == null ? 0 : step.getAttemptCount(),
                        step.getLatencyMs(),
                        step.getErrorCode(),
                        step.getErrorMessage(),
                        step.getStartedTime(),
                        step.getFinishedTime()
                ))
                .toList();
        return new AgentRunDetailResponse(
                run.getId(),
                run.getAiJobId(),
                run.getResumeId(),
                run.getStatus(),
                run.getCheckpointStepNo() == null ? 0 : run.getCheckpointStepNo(),
                run.getTotalSteps() == null ? 0 : run.getTotalSteps(),
                run.getErrorCode(),
                run.getErrorMessage(),
                steps
        );
    }

    private String safeGoalSummary(AiJobEntity job) {
        String hash = job.getRequestHash();
        String shortHash = hash == null ? "unknown" : hash.substring(0, Math.min(12, hash.length()));
        return "优化目标岗位简历（请求指纹 " + shortHash + "）";
    }
}
