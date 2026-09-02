package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.agent.service.messaging.AgentJobDispatchService;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 在所有 Claim 已回答后，把 Step、Run、Job 从人工等待原子恢复。
 *
 * <p>恢复事件在事务提交后才会被调度器处理，因此任何一层条件更新失败都会回滚，
 * 不会出现 Job 已排队但 Run 仍在等待的撕裂状态。</p>
 */
@Service
@RequiredArgsConstructor
public class HumanConfirmationResumeService {
    private final AgentRunMapper runMapper;
    private final AgentStepMapper stepMapper;
    private final HumanConfirmationMapper confirmationMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AiJobMapper aiJobMapper;
    private final AgentJobDispatchService dispatchService;

    @Transactional
    public ResumeOutcome resumeIfReady(Long runId, String username) {
        AgentRunEntity run = runMapper.findOwnedForUpdate(runId, username);
        if (run == null) {
            return ResumeOutcome.notFound();
        }
        if (!AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                run.getWorkflowVersion()
        ) || !AgentRunStatus.WAITING_HUMAN.name().equals(run.getStatus())) {
            return ResumeOutcome.notWaiting(run.getAiJobId());
        }

        AgentStepEntity step = stepMapper.findWaitingHumanForUpdate(runId);
        if (step == null
                || !AgentStepType.FACT_CHECK.name().equals(step.getStepType())
                || !AgentStepStatus.WAITING_HUMAN.name().equals(step.getStatus())
                || step.getExecutionToken() != null
                || step.getOutputArtifactId() == null
                || run.getCheckpointStepNo() == null
                || run.getCheckpointStepNo() != step.getStepNo() - 1) {
            throw new IllegalStateException("人工等待的 Run/Step 状态不一致");
        }

        List<HumanConfirmationEntity> confirmations =
                confirmationMapper.findByRunAndStepForUpdate(runId, step.getId());
        if (confirmations == null || confirmations.isEmpty()) {
            throw new IllegalStateException("人工等待步骤缺少确认记录");
        }
        if (confirmations.stream().anyMatch(item ->
                !Objects.equals(username, item.getOwnerUsername())
                        || !Objects.equals(
                        step.getOutputArtifactId(),
                        item.getAssessmentArtifactId()
                ))) {
            throw new IllegalStateException("人工确认归属或评估版本不一致");
        }
        if (confirmations.stream().anyMatch(item ->
                HumanConfirmationStatus.CANCELLED.name().equals(
                        item.getStatus()
                ))) {
            throw new IllegalStateException("已取消的人工确认不能恢复执行");
        }
        if (confirmations.stream().anyMatch(item ->
                HumanConfirmationStatus.PENDING.name().equals(item.getStatus())
        )) {
            return ResumeOutcome.pending(run.getAiJobId());
        }
        if (confirmations.stream().anyMatch(item ->
                !HumanConfirmationStatus.ANSWERED.name().equals(
                        item.getStatus()
                ))) {
            throw new IllegalStateException("人工确认包含未知状态");
        }

        LocalDateTime waitStartedAt = confirmations.stream()
                .map(HumanConfirmationEntity::getCreateTime)
                .filter(Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElseThrow(() -> new IllegalStateException(
                        "人工确认缺少等待开始时间"
                ));
        LocalDateTime now = stepMapper.currentDatabaseTime();
        if (now == null || waitStartedAt.isAfter(now)) {
            throw new IllegalStateException("数据库时间或人工等待时间不合法");
        }
        if (runPolicyMapper.extendDeadlineForHumanWait(
                runId,
                waitStartedAt,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "无法顺延人工等待期间的 Run 截止时间，runId=" + runId
            );
        }
        if (stepMapper.resumeWaitingHuman(
                step.getId(),
                runId,
                step.getOutputArtifactId(),
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "事实检查步骤已被其他请求处理，stepId=" + step.getId()
            );
        }
        if (runMapper.resumeWaitingHuman(
                runId,
                username,
                step.getStepNo() - 1,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "Agent Run 已被其他请求处理，runId=" + runId
            );
        }
        if (aiJobMapper.resumeWaitingHuman(
                run.getAiJobId(),
                username,
                now
        ) != 1) {
            throw new AgentExecutionSupersededException(
                    "外层 AI 任务已被其他请求处理，jobId="
                            + run.getAiJobId()
            );
        }
        if (run.getDispatchVersion() == null) {
            throw new IllegalStateException("人工等待的 Run 缺少调度代次");
        }
        dispatchService.request(
                run.getAiJobId(),
                run.getId(),
                run.getDispatchVersion() + 1
        );
        return ResumeOutcome.resumed(run.getAiJobId());
    }

    public record ResumeOutcome(
            boolean found,
            boolean waiting,
            boolean ready,
            boolean resumed,
            Long aiJobId
    ) {
        private static ResumeOutcome notFound() {
            return new ResumeOutcome(false, false, false, false, null);
        }

        private static ResumeOutcome notWaiting(Long jobId) {
            return new ResumeOutcome(true, false, false, false, jobId);
        }

        private static ResumeOutcome pending(Long jobId) {
            return new ResumeOutcome(true, true, false, false, jobId);
        }

        private static ResumeOutcome resumed(Long jobId) {
            return new ResumeOutcome(true, true, true, true, jobId);
        }
    }
}
