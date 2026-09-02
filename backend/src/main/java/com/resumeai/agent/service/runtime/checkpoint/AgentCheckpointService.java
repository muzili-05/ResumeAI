package com.resumeai.agent.service.runtime.checkpoint;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.service.evidence.ResumeEvidenceService;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.planning.ExecutionPlan;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.tool.AgentToolExecutionException;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 将一个成功步骤、其不可变产物和 Run 游标原子提交。
 *
 * <p>这是 A1 的检查点边界。三者中任何一个写入失败，整个事务都会回滚。</p>
 */
@Service
@RequiredArgsConstructor
public class AgentCheckpointService {
    private final AgentRunMapper runMapper;
    private final AgentStepMapper stepMapper;
    private final AgentArtifactMapper artifactMapper;
    private final AiJobMapper aiJobMapper;
    private final FixedAgentWorkflowDefinition workflow;
    private final AgentArtifactCodec artifactCodec;
    private final ObjectMapper objectMapper;
    private final AgentRunInputService runInputService;
    private final ResumeEvidenceService resumeEvidenceService;
    private final AgentPlanningPersistenceService planningPersistence;
    private final AgentToolCallPersistenceService toolCallPersistence;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepPolicyMapper stepPolicyMapper;
    private final AgentRuntimeProperties properties;
    private final HumanConfirmationPersistenceService humanConfirmationPersistence;

    @Transactional
    public void complete(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken,
            AgentStepOutput output,
            long stepLatencyMs,
            long totalLatencyMs
    ) {
        var definition = workflow.require(
                run.getWorkflowVersion(),
                step.getStepNo()
        );
        if (definition.artifactType() != output.artifactType()) {
            throw new IllegalStateException(
                    "步骤产物类型不符合固定协议，stepId=" + step.getId()
            );
        }
        validateToolContract(definition.toolContract(), output.artifactContent(), step);
        AgentRunEntity locked = lockRunningAtCheckpoint(run.getId(), step.getStepNo() - 1);
        if (!locked.getId().equals(step.getRunId())) {
            throw new IllegalStateException("步骤不属于当前 Run");
        }

        LocalDateTime now = requireDatabaseNow();
        requireCheckpointWithinDeadline(locked, now);
        requireStepWithinDeadline(locked, step, executionToken, now);
        persistEvidenceAnchors(locked, step, output, now);
        AgentArtifactEntity artifact = persistArtifact(
                run,
                step,
                output,
                nextArtifactVersion(run, step, output),
                now
        );

        materializePlanIfNeeded(locked, step, output, artifact, now);
        completeToolCallIfNeeded(
                locked,
                step,
                executionToken,
                definition.toolContract(),
                output,
                artifact
        );

        if (stepMapper.markSucceeded(
                step.getId(),
                executionToken,
                output.outputSummary(),
                artifact.getId(),
                stepLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "步骤执行令牌已失效，stepId=" + step.getId()
            );
        }
        clearStepPolicyLeaseIfPresent(step.getId(), now);

        if (step.getStepNo().equals(locked.getTotalSteps())) {
            completeFinalStep(
                    job,
                    locked,
                    step,
                    artifact,
                    output,
                    totalLatencyMs,
                    now
            );
            return;
        }

        if (runMapper.advanceCheckpoint(
                locked.getId(),
                step.getStepNo() - 1,
                step.getStepNo(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 检查点已经变化，runId=" + locked.getId()
            );
        }
        if (aiJobMapper.touchRunning(
                job.getId(),
                job.getExecutionToken(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务已不再运行，jobId=" + job.getId()
            );
        }
    }

    /**
     * A4 事实检查没有证据时原子提交“评估结果 + 确认问题 + 三层等待状态”。
     * 该事务不推进 Run 检查点，回答后只需重跑当前 FACT_CHECK。
     */
    @Transactional
    public int waitForHuman(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken,
            AgentStepOutput output,
            long stepLatencyMs
    ) {
        var definition = workflow.require(
                run.getWorkflowVersion(),
                step.getStepNo()
        );
        if (!workflow.isFactHuman(run.getWorkflowVersion())
                || !AgentStepType.FACT_CHECK.name().equals(step.getStepType())
                || output.artifactType() != AgentArtifactType.FACT_CHECK_REPORT
                || !output.waitingHuman()
                || !(output.artifactContent()
                instanceof ToolArtifactEnvelope<?> envelope)
                || !(envelope.data()
                instanceof EvidenceFactCheckModels.Report report)
                || Boolean.TRUE.equals(report.passed())) {
            throw new IllegalStateException("只有 A4 事实门禁可以进入人工等待");
        }
        validateToolContract(
                definition.toolContract(),
                output.artifactContent(),
                step
        );
        AgentRunEntity locked = lockRunningAtCheckpoint(
                run.getId(),
                step.getStepNo() - 1
        );
        if (!locked.getId().equals(step.getRunId())
                || artifactMapper.findLatestByType(
                run.getId(),
                AgentArtifactType.FACT_CHECK_REPORT.name()
        ) != null) {
            throw new IllegalStateException("人工等待评估已经提交或上下文不一致");
        }
        LocalDateTime now = requireDatabaseNow();
        requireCheckpointWithinDeadline(locked, now);
        requireStepWithinDeadline(locked, step, executionToken, now);
        AgentArtifactEntity artifact = persistArtifact(
                run,
                step,
                output,
                1,
                now
        );
        completeToolCallIfNeeded(
                locked,
                step,
                executionToken,
                definition.toolContract(),
                output,
                artifact
        );
        int confirmationCount = humanConfirmationPersistence.createPending(
                locked,
                step,
                artifact,
                report,
                now
        );
        if (stepMapper.markWaitingHuman(
                step.getId(),
                executionToken,
                output.outputSummary(),
                artifact.getId(),
                stepLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "步骤执行令牌已失效，stepId=" + step.getId()
            );
        }
        clearStepPolicyLeaseIfPresent(step.getId(), now);
        if (runMapper.markWaitingHuman(
                locked.getId(),
                step.getStepNo() - 1,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 无法进入人工等待，runId=" + locked.getId()
            );
        }
        if (aiJobMapper.markWaitingHuman(
                job.getId(),
                job.getExecutionToken(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务无法进入人工等待，jobId=" + job.getId()
            );
        }
        return confirmationCount;
    }

    private AgentArtifactEntity persistArtifact(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepOutput output,
            int version,
            LocalDateTime now
    ) {
        AgentArtifactCodec.EncodedArtifact encoded =
                artifactCodec.encode(output.artifactContent());
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setRunId(run.getId());
        artifact.setProducerStepId(step.getId());
        artifact.setArtifactType(output.artifactType().name());
        artifact.setArtifactVersion(version);
        artifact.setContentJson(encoded.contentJson());
        artifact.setContentHash(encoded.contentHash());
        artifact.setCreateTime(now);
        if (artifactMapper.insert(artifact) != 1 || artifact.getId() == null) {
            throw new IllegalStateException("无法持久化 Agent Artifact");
        }
        return artifact;
    }

    private int nextArtifactVersion(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepOutput output
    ) {
        if (!workflow.isFactHuman(run.getWorkflowVersion())
                || !AgentStepType.FACT_CHECK.name().equals(step.getStepType())) {
            return 1;
        }
        AgentArtifactEntity latest = artifactMapper.findLatestByType(
                run.getId(),
                output.artifactType().name()
        );
        return latest == null ? 1 : latest.getArtifactVersion() + 1;
    }

    private void completeToolCallIfNeeded(
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken,
            AgentToolContract expectedContract,
            AgentStepOutput output,
            AgentArtifactEntity artifact
    ) {
        if (output.toolCallId() == null) {
            if (workflow.isControlled(run.getWorkflowVersion())
                    && expectedContract != null) {
                throw new IllegalStateException(
                        "A3 工具步骤缺少 tool_call 检查点引用，stepId="
                                + step.getId()
                );
            }
            return;
        }
        if (expectedContract == null
                || output.toolCallLatencyMs() == null
                || output.toolResultSource() == null) {
            throw new IllegalStateException(
                    "普通步骤不能提交工具调用检查点，stepId=" + step.getId()
            );
        }
        toolCallPersistence.completeInCheckpoint(
                new AgentToolCallPersistenceService.SuccessCommand(
                        output.toolCallId(),
                        run.getId(),
                        step.getId(),
                        executionToken,
                        artifact.getContentHash(),
                        artifact.getId(),
                        output.toolResultSource(),
                        output.toolCallLatencyMs()
                )
        );
    }

    private void materializePlanIfNeeded(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepOutput output,
            AgentArtifactEntity planArtifact,
            LocalDateTime now
    ) {
        if (!AgentStepType.PLAN.name().equals(step.getStepType())) {
            return;
        }
        if (!workflow.isControlled(run.getWorkflowVersion())
                || output.artifactType() != AgentArtifactType.EXECUTION_PLAN
                || !(output.artifactContent() instanceof ExecutionPlan plan)
                || !run.getWorkflowVersion().equals(plan.workflowVersion())) {
            throw new IllegalStateException("PLAN 步骤没有提交权威执行计划");
        }
        Map<String, Long> stepIdsByNode = new LinkedHashMap<>();
        for (var node : plan.nodes()) {
            var definition = workflow.require(
                    run.getWorkflowVersion(),
                    node.stepNo()
            );
            if (definition.stepType() != node.stepType()
                    || definition.artifactType() != node.artifactType()
                    || definition.toolContract() == null
                    || !definition.toolContract().toolName()
                    .equals(node.toolName())
                    || !definition.toolContract().toolVersion()
                    .equals(node.toolVersion())) {
                throw new IllegalStateException(
                        "执行计划节点与版本化工作流不一致，nodeId="
                                + node.nodeId()
                );
            }
            AgentStepEntity materialized = new AgentStepEntity();
            materialized.setRunId(run.getId());
            materialized.setStepNo(node.stepNo());
            materialized.setStepType(node.stepType().name());
            materialized.setStatus(AgentStepStatus.PENDING.name());
            materialized.setInputSummary(definition.inputSummary());
            materialized.setAttemptCount(0);
            materialized.setCreateTime(now);
            materialized.setUpdateTime(now);
            if (stepMapper.insert(materialized) != 1
                    || materialized.getId() == null) {
                throw new IllegalStateException(
                        "无法物化计划节点，nodeId=" + node.nodeId()
                );
            }
            stepIdsByNode.put(node.nodeId(), materialized.getId());
        }
        planningPersistence.materializeAcceptedPlan(
                run.getId(),
                plan,
                planArtifact.getId(),
                Map.copyOf(stepIdsByNode)
        );
    }

    private void validateToolContract(
            AgentToolContract expected,
            Object content,
            AgentStepEntity step
    ) {
        if (expected == null) {
            if (content instanceof ToolArtifactEnvelope<?>) {
                throw new IllegalStateException(
                        "普通步骤不能提交未声明的工具 envelope，stepId=" + step.getId()
                );
            }
            return;
        }
        if (!(content instanceof ToolArtifactEnvelope<?> envelope)
                || !expected.toolName().equals(envelope.toolName())
                || !expected.toolVersion().equals(envelope.toolVersion())
                || !expected.inputSchema().equals(envelope.inputSchema())
                || !expected.outputSchema().equals(envelope.outputSchema())
                || !expected.schemaVersion().equals(envelope.schemaVersion())) {
            throw new IllegalStateException(
                    "工具产物与固定步骤契约不一致，stepId=" + step.getId()
            );
        }
    }

    private void persistEvidenceAnchors(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentStepOutput output,
            LocalDateTime now
    ) {
        if (output.evidenceAnchors().isEmpty()) {
            return;
        }
        if (!com.resumeai.agent.model.AgentStepType.EXTRACT_EVIDENCE
                .name().equals(step.getStepType())
                || output.artifactType()
                != AgentArtifactType.RESUME_EVIDENCE_SNAPSHOT
                || !(output.artifactContent() instanceof ToolArtifactEnvelope<?> envelope)
                || !(envelope.data()
                instanceof com.resumeai.agent.tool.model.ResumeEvidenceModels.EvidenceSet set)
                || !set.evidence().equals(output.evidenceAnchors())) {
            throw new IllegalStateException("只有证据提取步骤可以提交证据锚点");
        }
        var runInput = runInputService.require(run.getId());
        if (!run.getResumeId().equals(set.resumeId())
                || !runInput.getResumeContentVersion()
                .equals(set.resumeContentVersion())) {
            throw new IllegalStateException("证据集合不属于当前 Run 的简历版本");
        }
        for (var evidence : output.evidenceAnchors()) {
            var anchor = resumeEvidenceService.createAnchor(
                    run.getOwnerUsername(),
                    run.getResumeId(),
                    runInput.getResumeContentVersion(),
                    evidence.sourceText(),
                    evidence.sourceStart(),
                    evidence.sourceEnd(),
                    evidence.lineStart(),
                    evidence.lineEnd(),
                    evidence.sourcePage(),
                    now
            );
            if (!anchor.getEvidenceId().equals(evidence.evidenceId())
                    || !anchor.getSourceTextSha256().equals(
                    evidence.sourceTextSha256())) {
                throw new IllegalStateException(
                        "工具证据 ID 或原文哈希与服务端锚点不一致"
                );
            }
            resumeEvidenceService.persist(anchor);
        }
    }

    @Transactional
    public void fail(
            AiJobEntity job,
            Long runId,
            Long stepId,
            String executionToken,
            String errorCode,
            String errorMessage,
            long stepLatencyMs,
            long totalLatencyMs
    ) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        if (locked == null || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())) {
            throw new AgentExecutionSupersededException(
                    "Run 已停止，丢弃迟到失败结果，runId=" + runId
            );
        }
        LocalDateTime now = requireDatabaseNow();
        boolean controlled = workflow.isControlled(locked.getWorkflowVersion());
        if (controlled) {
            AgentStepEntity lockedStep = requireActiveStep(
                    runId,
                    stepId,
                    executionToken
            );
            if (AgentStepType.PLAN.name().equals(lockedStep.getStepType())) {
                String rejectionCode = errorCode != null
                        && errorCode.startsWith("PLAN_")
                        ? errorCode
                        : "PLAN_EXECUTION_FAILED";
                planningPersistence.rejectPlan(
                        new AgentPlanningPersistenceService.RejectedPlanCommand(
                                runId,
                                null,
                                rejectionCode
                        )
                );
                errorCode = rejectionCode;
                errorMessage = "受控计划未通过服务端安全策略";
            }
            toolCallPersistence.failRunningAtCheckpoint(
                    runId,
                    stepId,
                    executionToken,
                    stepLatencyMs
            );
        }
        if (stepMapper.markFailed(
                stepId,
                executionToken,
                errorCode,
                errorMessage,
                stepLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                "步骤执行令牌已失效，丢弃迟到失败结果，stepId=" + stepId
            );
        }
        if (controlled) {
            toolCallPersistence.cancelInTransaction(runId);
            stepMapper.cancelOtherRunning(runId, stepId, now);
            stepPolicyMapper.clearLeasesByRun(runId, now);
        } else {
            clearStepPolicyLeaseIfPresent(stepId, now);
        }
        if (runMapper.markFailed(runId, errorCode, errorMessage, now) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 状态已经变化，runId=" + runId
            );
        }
        if (aiJobMapper.markFailed(
                job.getId(),
                job.getExecutionToken(),
                errorCode,
                errorMessage,
                totalLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务已经变化，jobId=" + job.getId()
            );
        }
    }

    /**
     * Step 认领阶段发生不可恢复的内部错误时，原子收敛尚未开始或刚被认领的
     * Step、Run 与外层 Job。该路径不依赖 execution token，必须先持有 Run
     * 和 Step 行锁，防止覆盖另一个合法执行器的检查点。
     */
    @Transactional
    public void failBeforeExecution(
            AiJobEntity job,
            Long runId,
            Long stepId,
            String attemptedExecutionToken,
            int expectedAttemptCount,
            String errorCode,
            String errorMessage,
            long totalLatencyMs
    ) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        AgentStepEntity step = stepMapper.findByIdForUpdate(stepId);
        boolean sameRolledBackAttempt = step != null
                && AgentStepStatus.PENDING.name().equals(step.getStatus())
                && Objects.equals(
                expectedAttemptCount,
                step.getAttemptCount()
        );
        boolean sameCommittedAttempt = step != null
                && AgentStepStatus.RUNNING.name().equals(step.getStatus())
                && Objects.equals(
                attemptedExecutionToken,
                step.getExecutionToken()
        )
                && Objects.equals(
                expectedAttemptCount + 1,
                step.getAttemptCount()
        );
        if (locked == null
                || step == null
                || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())
                || !Objects.equals(runId, step.getRunId())
                || attemptedExecutionToken == null
                || attemptedExecutionToken.isBlank()
                || expectedAttemptCount < 0
                || (!sameRolledBackAttempt && !sameCommittedAttempt)) {
            throw new AgentExecutionSupersededException(
                    "认领失败终态已被其他执行器处理，stepId=" + stepId
            );
        }

        LocalDateTime now = requireDatabaseNow();
        if (workflow.isControlled(locked.getWorkflowVersion())) {
            toolCallPersistence.cancelInTransaction(runId);
            stepPolicyMapper.clearLeasesByRun(runId, now);
            if (AgentStepType.PLAN.name().equals(step.getStepType())) {
                planningPersistence.rejectPlan(
                        new AgentPlanningPersistenceService.RejectedPlanCommand(
                                runId,
                                null,
                                "PLAN_EXECUTION_FAILED"
                        )
                );
                errorCode = "PLAN_EXECUTION_FAILED";
                errorMessage = "受控计划未通过服务端安全策略";
            }
        }
        if (stepMapper.markUnfinishedFailed(
                runId,
                stepId,
                errorCode,
                errorMessage,
                0,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法提交认领失败 Step 终态，stepId=" + stepId
            );
        }
        if (workflow.isControlled(locked.getWorkflowVersion())) {
            stepMapper.cancelOtherRunning(runId, stepId, now);
        }
        if (runMapper.markFailed(
                runId,
                errorCode,
                errorMessage,
                now
        ) != 1
                || aiJobMapper.markFailed(
                job.getId(),
                job.getExecutionToken(),
                errorCode,
                errorMessage,
                totalLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法提交认领失败终态，runId=" + runId
            );
        }
    }

    /**
     * 外层处理器最后一道异常边界：只要 Agent Run 已存在，就在一个事务里同步
     * 收敛 ToolCall、活动 Step、Run 与 AI Job，禁止出现 Job 单边 FAILED。
     *
     * @return {@code false} 表示异常发生在 Run 创建之前，调用方可只失败 Job。
     */
    @Transactional
    public boolean convergeUnexpectedFailure(
            AiJobEntity job,
            String errorCode,
            String errorMessage,
            long totalLatencyMs
    ) {
        AgentRunEntity found = runMapper.findByAiJobId(job.getId());
        if (found == null) {
            return false;
        }
        AgentRunEntity locked = runMapper.findByIdForUpdate(found.getId());
        if (locked == null) {
            return false;
        }
        if (job.getExecutionToken() == null
                || !Objects.equals(
                job.getId(),
                aiJobMapper.lockActiveClaim(
                        job.getId(),
                        job.getExecutionToken()
                )
        )) {
            throw new AgentExecutionSupersededException(
                    "外层 AI Job 执行代次已变化，jobId=" + job.getId()
            );
        }
        if (AgentRunStatus.SUCCEEDED.name().equals(locked.getStatus())
                || AgentRunStatus.CANCELLED.name().equals(locked.getStatus())) {
            return true;
        }

        LocalDateTime now = requireDatabaseNow();
        if (AgentRunStatus.FAILED.name().equals(locked.getStatus())) {
            aiJobMapper.markFailed(
                    job.getId(),
                    job.getExecutionToken(),
                    locked.getErrorCode(),
                    locked.getErrorMessage(),
                    totalLatencyMs,
                    now
            );
            return true;
        }

        boolean controlled = workflow.isControlled(locked.getWorkflowVersion());
        String safeMessage = controlled
                ? "Agent 内部状态异常，已安全终止本次执行"
                : errorMessage;
        AgentStepEntity unfinished =
                stepMapper.findFirstUnfinishedForUpdate(locked.getId());
        if (controlled) {
            toolCallPersistence.cancelInTransaction(locked.getId());
        }
        if (unfinished != null) {
            if (stepMapper.markUnfinishedFailed(
                    locked.getId(),
                    unfinished.getId(),
                    errorCode,
                    safeMessage,
                    0,
                    now
            ) != 1) {
                throw new AgentExecutionSupersededException(
                        "无法收敛异常 Step，stepId=" + unfinished.getId()
                );
            }
            if (controlled) {
                stepMapper.cancelOtherRunning(
                        locked.getId(),
                        unfinished.getId(),
                        now
                );
            }
        }
        if (controlled) {
            stepPolicyMapper.clearLeasesByRun(locked.getId(), now);
        }
        if (runMapper.markActiveFailed(
                locked.getId(),
                errorCode,
                safeMessage,
                now
        ) != 1
                || aiJobMapper.markFailed(
                job.getId(),
                job.getExecutionToken(),
                errorCode,
                safeMessage,
                totalLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法提交 Agent 统一异常终态，runId=" + locked.getId()
            );
        }
        return true;
    }

    /**
     * 原子记录工具失败，并在冻结尝试/调用/模型预算允许时安排有限重试。
     */
    @Transactional
    public ToolFailureOutcome failTool(
            AiJobEntity job,
            Long runId,
            Long stepId,
            String executionToken,
            AgentToolExecutionException failure,
            long totalLatencyMs
    ) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        if (locked == null
                || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())) {
            throw new AgentExecutionSupersededException(
                    "Run 已停止，丢弃迟到工具失败，runId=" + runId
            );
        }
        AgentStepEntity step = requireActiveStep(
                runId,
                stepId,
                executionToken
        );
        var stepPolicy = stepPolicyMapper.findByStepId(stepId);
        var runPolicy = runPolicyMapper.findByRunIdForUpdate(runId);
        if (stepPolicy == null
                || runPolicy == null
                || !Objects.equals(runId, stepPolicy.getRunId())) {
            throw new IllegalStateException("A3 工具步骤缺少冻结策略");
        }

        toolCallPersistence.failInExecution(
                new AgentToolCallPersistenceService.FailureCommand(
                        failure.toolCallId(),
                        runId,
                        stepId,
                        executionToken,
                        failure.callStatus(),
                        failure.safeErrorCode(),
                        failure.retryable(),
                        failure.latencyMs()
                )
        );
        LocalDateTime now = requireDatabaseNow();
        long retryDelayMs = retryDelayMs(step.getAttemptCount());
        boolean retry = canRetry(
                failure,
                step,
                stepPolicy,
                runPolicy,
                now.plusNanos(retryDelayMs * 1_000_000)
        );
        if (retry) {
            String safeMessage = "工具暂时失败，已按冻结策略安排有限重试";
            if (stepMapper.scheduleRetry(
                    stepId,
                    executionToken,
                    failure.safeErrorCode(),
                    safeMessage,
                    failure.latencyMs(),
                    now
            ) != 1
                    || stepPolicyMapper.scheduleRetry(
                    stepId,
                    now.plusNanos(retryDelayMs * 1_000_000),
                    now
            ) != 1
                    || aiJobMapper.touchRunning(
                    job.getId(),
                    job.getExecutionToken(),
                    now
            ) != 1) {
                throw new AgentExecutionSupersededException(
                        "工具重试状态已经变化，stepId=" + stepId
                );
            }
            return new ToolFailureOutcome(true, retryDelayMs);
        }

        markTerminalFailure(
                job,
                runId,
                stepId,
                executionToken,
                failure.safeErrorCode(),
                "工具执行失败或已耗尽冻结重试预算",
                failure.latencyMs(),
                totalLatencyMs,
                now
        );
        return new ToolFailureOutcome(false, 0);
    }

    /**
     * 把超过冻结总期限且仍在运行的 A3 Run 收敛为一致终态。
     *
     * <p>该方法可被正常循环和迟到结果分支重复调用；未过期、历史 A2 或已终态时不做
     * 任何修改。ToolCall 必须先终止，再清除 Step execution token。</p>
     */
    @Transactional
    public boolean expireControlledRunIfNeeded(
            AiJobEntity job,
            Long runId,
            long totalLatencyMs
    ) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        if (locked == null
                || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())
                || !workflow.isControlled(locked.getWorkflowVersion())) {
            return false;
        }
        if (job == null
                || !Objects.equals(job.getId(), locked.getAiJobId())
                || totalLatencyMs < 0) {
            throw new IllegalArgumentException(
                    "过期收敛命令与 Agent Run 上下文不一致"
            );
        }
        if (!Objects.equals(
                job.getId(),
                aiJobMapper.lockActiveClaim(
                        job.getId(),
                        job.getExecutionToken()
                )
        )) {
            throw new AgentExecutionSupersededException(
                    "外层 AI Job 执行代次已变化，jobId=" + job.getId()
            );
        }
        var policy = runPolicyMapper.findByRunIdForUpdate(runId);
        LocalDateTime now = requireDatabaseNow();
        if (policy == null || policy.getDeadlineAt() == null) {
            throw new IllegalStateException("A3 Run 缺少冻结总截止时间");
        }
        if (now.isBefore(policy.getDeadlineAt())) {
            return false;
        }
        String errorCode = "AGENT_RUN_DEADLINE_EXCEEDED";
        String errorMessage = "Agent Run 已超过冻结的执行期限";
        failExpiredRunState(
                runId,
                errorCode,
                errorMessage,
                now,
                true
        );
        if (aiJobMapper.markFailed(
                job.getId(),
                job.getExecutionToken(),
                errorCode,
                errorMessage,
                totalLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务状态已经变化，runId=" + runId
            );
        }
        return true;
    }

    /**
     * 调度器直接原子收敛过期 Run，不先把 Job 改回 PENDING，因此不会在短扫描
     * 周期下反复清空新执行器的 token。
     */
    @Transactional
    public boolean expireControlledRunFromScheduler(Long runId) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        if (locked == null
                || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())
                || !workflow.isControlled(locked.getWorkflowVersion())) {
            return false;
        }
        if (!Objects.equals(
                locked.getAiJobId(),
                aiJobMapper.lockActiveForDeadline(locked.getAiJobId())
        )) {
            return false;
        }
        var policy = runPolicyMapper.findByRunIdForUpdate(runId);
        LocalDateTime now = requireDatabaseNow();
        if (policy == null || policy.getDeadlineAt() == null) {
            throw new IllegalStateException("A3 Run 缺少冻结总截止时间");
        }
        if (now.isBefore(policy.getDeadlineAt())) {
            return false;
        }
        String errorCode = "AGENT_RUN_DEADLINE_EXCEEDED";
        String errorMessage = "Agent Run 已超过冻结的执行期限";
        failExpiredRunState(
                runId,
                errorCode,
                errorMessage,
                now,
                false
        );
        if (aiJobMapper.markDeadlineFailed(
                locked.getAiJobId(),
                errorCode,
                errorMessage,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "调度器无法提交过期 Job 终态，runId=" + runId
            );
        }
        return true;
    }

    private void failExpiredRunState(
            Long runId,
            String errorCode,
            String errorMessage,
            LocalDateTime now,
            boolean requireUnfinishedStep
    ) {
        toolCallPersistence.cancelInTransaction(runId);
        int failedSteps =
                stepMapper.failFirstUnfinishedByDeadline(runId, now);
        if (requireUnfinishedStep && failedSteps != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 没有唯一的未完成步骤，runId=" + runId
            );
        }
        stepMapper.cancelUnfinished(runId, now);
        stepPolicyMapper.clearLeasesByRun(runId, now);
        if (runMapper.markFailed(
                runId,
                errorCode,
                errorMessage,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法提交过期 Run 终态，runId=" + runId
            );
        }
    }

    private AgentStepEntity requireActiveStep(
            Long runId,
            Long stepId,
            String executionToken
    ) {
        AgentStepEntity step = stepMapper.findByIdForUpdate(stepId);
        if (step == null
                || !Objects.equals(runId, step.getRunId())
                || !AgentStepStatus.RUNNING.name().equals(step.getStatus())
                || !Objects.equals(executionToken, step.getExecutionToken())) {
            throw new AgentExecutionSupersededException(
                    "步骤执行令牌已失效，stepId=" + stepId
            );
        }
        return step;
    }

    private boolean canRetry(
            AgentToolExecutionException failure,
            AgentStepEntity step,
            com.resumeai.agent.entity.AgentStepPolicyEntity stepPolicy,
            com.resumeai.agent.entity.AgentRunPolicyEntity runPolicy,
            LocalDateTime nextRetryTime
    ) {
        return failure.retryable()
                && "RETRY_THEN_FAIL".equals(stepPolicy.getFailurePolicy())
                && step.getAttemptCount() < stepPolicy.getMaxAttempts()
                && runPolicy.getUsedToolCalls() < runPolicy.getMaxToolCalls()
                && runPolicy.getUsedModelCalls() + stepPolicy.getModelCallCost()
                <= runPolicy.getMaxModelCalls()
                && nextRetryTime.isBefore(runPolicy.getDeadlineAt());
    }

    private long retryDelayMs(int attemptCount) {
        long delay = properties.getRetryInitialBackoffMs();
        for (int current = 1; current < attemptCount; current++) {
            delay = Math.min(
                    properties.getRetryMaxBackoffMs(),
                    delay > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : delay * 2
            );
        }
        return Math.min(delay, properties.getRetryMaxBackoffMs());
    }

    private void markTerminalFailure(
            AiJobEntity job,
            Long runId,
            Long stepId,
            String executionToken,
            String errorCode,
            String errorMessage,
            long stepLatencyMs,
            long totalLatencyMs,
            LocalDateTime now
    ) {
        toolCallPersistence.cancelInTransaction(runId);
        if (stepMapper.markFailed(
                stepId,
                executionToken,
                errorCode,
                errorMessage,
                stepLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                "步骤执行令牌已失效，丢弃迟到失败结果，stepId=" + stepId
            );
        }
        stepMapper.cancelOtherRunning(runId, stepId, now);
        stepPolicyMapper.clearLeasesByRun(runId, now);
        if (runMapper.markFailed(runId, errorCode, errorMessage, now) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 状态已经变化，runId=" + runId
            );
        }
        if (aiJobMapper.markFailed(
                job.getId(),
                job.getExecutionToken(),
                errorCode,
                errorMessage,
                totalLatencyMs,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务已经变化，jobId=" + job.getId()
            );
        }
    }

    public record ToolFailureOutcome(
            boolean retryScheduled,
            long retryDelayMs
    ) {
    }

    private void clearStepPolicyLeaseIfPresent(
            Long stepId,
            LocalDateTime now
    ) {
        if (stepPolicyMapper.findByStepId(stepId) != null
                && stepPolicyMapper.clearLease(stepId, now) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法清理步骤租约，stepId=" + stepId
            );
        }
    }

    private void requireCheckpointWithinDeadline(
            AgentRunEntity run,
            LocalDateTime now
    ) {
        if (!workflow.isControlled(run.getWorkflowVersion())) {
            return;
        }
        var policy = runPolicyMapper.findByRunIdForUpdate(run.getId());
        if (policy == null || policy.getDeadlineAt() == null) {
            throw new IllegalStateException("A3 Run 缺少冻结总截止时间");
        }
        if (!now.isBefore(policy.getDeadlineAt())) {
            throw new AgentExecutionSupersededException(
                    "Run 执行期限已到，拒绝迟到检查点，runId=" + run.getId()
            );
        }
    }

    private void requireStepWithinDeadline(
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken,
            LocalDateTime now
    ) {
        if (!workflow.isControlled(run.getWorkflowVersion())) {
            return;
        }
        if (!AgentStepStatus.RUNNING.name().equals(step.getStatus())
                || !Objects.equals(executionToken, step.getExecutionToken())) {
            throw new AgentExecutionSupersededException(
                    "步骤执行令牌已失效，stepId=" + step.getId()
            );
        }

        var runPolicy = runPolicyMapper.findByRunIdForUpdate(run.getId());
        if (runPolicy == null
                || runPolicy.getDeadlineAt() == null
                || runPolicy.getStepTimeoutMs() == null
                || runPolicy.getStepTimeoutMs() <= 0) {
            throw new IllegalStateException("A3 Run 缺少冻结单步截止策略");
        }
        AgentStepType stepType = AgentStepType.valueOf(step.getStepType());
        boolean controlStep = stepType == AgentStepType.VALIDATE_GOAL
                || stepType == AgentStepType.PLAN;
        LocalDateTime stepDeadline;
        if (controlStep) {
            LocalDateTime startedAt = step.getStartedTime() == null
                    ? step.getUpdateTime()
                    : step.getStartedTime();
            if (startedAt == null) {
                throw new IllegalStateException(
                        "A3 控制步骤缺少认领时间，stepId=" + step.getId()
                );
            }
            LocalDateTime timeoutAt = startedAt.plusNanos(
                    runPolicy.getStepTimeoutMs() * 1_000_000
            );
            stepDeadline = runPolicy.getDeadlineAt().isBefore(timeoutAt)
                    ? runPolicy.getDeadlineAt()
                    : timeoutAt;
        } else {
            var stepPolicy = stepPolicyMapper.findByStepId(step.getId());
            if (stepPolicy == null
                    || stepPolicy.getLeaseExpiresTime() == null) {
                throw new IllegalStateException(
                        "A3 工具步骤缺少活动租约，stepId=" + step.getId()
                );
            }
            stepDeadline = stepPolicy.getLeaseExpiresTime();
        }
        if (!now.isBefore(stepDeadline)) {
            throw new AgentExecutionSupersededException(
                    "步骤执行租约已到，拒绝迟到检查点，stepId=" + step.getId()
            );
        }
    }

    private AgentRunEntity lockRunningAtCheckpoint(Long runId, int expectedCheckpoint) {
        AgentRunEntity locked = runMapper.findByIdForUpdate(runId);
        if (locked == null
                || !AgentRunStatus.RUNNING.name().equals(locked.getStatus())
                || locked.getCheckpointStepNo() == null
                || locked.getCheckpointStepNo() != expectedCheckpoint) {
            throw new AgentExecutionSupersededException(
                    "Run 已停止或检查点已经变化，runId=" + runId
            );
        }
        return locked;
    }

    private LocalDateTime requireDatabaseNow() {
        LocalDateTime now = stepMapper.currentDatabaseTime();
        if (now == null) {
            throw new IllegalStateException("无法读取数据库权威时钟");
        }
        return now;
    }

    private void completeFinalStep(
            AiJobEntity job,
            AgentRunEntity locked,
            AgentStepEntity step,
            AgentArtifactEntity artifact,
            AgentStepOutput output,
            long totalLatencyMs,
            LocalDateTime now
    ) {
        if (output.finalResult() == null) {
            throw new IllegalStateException("最后一步缺少兼容 AI Job 的结果");
        }
        if (runMapper.markSucceeded(
                locked.getId(),
                step.getStepNo() - 1,
                step.getStepNo(),
                artifact.getId(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Run 最终状态已经变化，runId=" + locked.getId()
            );
        }
        try {
            String resultJson = objectMapper.writeValueAsString(output.finalResult());
            if (aiJobMapper.markSucceeded(
                    job.getId(),
                    job.getExecutionToken(),
                    resultJson,
                    output.finalResult().source(),
                    totalLatencyMs,
                    now
            ) != 1) {
                throw new AgentExecutionSupersededException(
                        "外层 AI 任务已不再运行，jobId=" + job.getId()
                );
            }
        } catch (AgentExecutionSupersededException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("无法保存最终 Agent 报告", exception);
        }
    }
}
