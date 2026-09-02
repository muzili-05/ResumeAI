package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.confirmation.HumanConfirmationJsonCodec;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.model.HumanConfirmationAnswerPayload;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.support.AgentToolHashing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 在 Agent 等待事务内创建逐 Claim、可版本校验的人工确认记录。 */
@Service
@RequiredArgsConstructor
public class HumanConfirmationPersistenceService {
    private static final String QUESTION =
            "以下候选内容缺少可追溯简历证据，是否确认作为本人事实保留？";
    private static final List<
            EvidenceFactCheckModels.ConfirmationDecision> OPTIONS = List.of(
            EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
            EvidenceFactCheckModels.ConfirmationDecision.REMOVE
    );

    private final HumanConfirmationMapper mapper;
    private final HumanConfirmationJsonCodec jsonCodec;

    public int createPending(
            AgentRunEntity run,
            AgentStepEntity step,
            AgentArtifactEntity assessment,
            EvidenceFactCheckModels.Report report,
            LocalDateTime now
    ) {
        if (run == null
                || step == null
                || assessment == null
                || report == null
                || Boolean.TRUE.equals(report.passed())
                || run.getId() == null
                || !run.getId().equals(step.getRunId())
                || !run.getId().equals(assessment.getRunId())
                || !step.getId().equals(assessment.getProducerStepId())
                || !mapper.findByRunAndStep(
                run.getId(),
                step.getId()
        ).isEmpty()) {
            throw new IllegalStateException("人工确认创建上下文不合法或已经存在");
        }
        List<EvidenceFactCheckModels.ClaimReview> pending =
                report.claimReviews().stream()
                        .filter(review ->
                                review.verdict()
                                        == EvidenceFactCheckModels.ClaimVerdict
                                        .NEEDS_CONFIRMATION)
                        .toList();
        if (pending.isEmpty()) {
            throw new AgentToolSchemaValidationException(
                    "事实门禁未通过但没有待确认 Claim"
            );
        }
        String optionsJson = jsonCodec.writeOptions(OPTIONS);
        for (var review : pending) {
            HumanConfirmationEntity entity = new HumanConfirmationEntity();
            entity.setRunId(run.getId());
            entity.setStepId(step.getId());
            entity.setAssessmentArtifactId(assessment.getId());
            entity.setOwnerUsername(run.getOwnerUsername());
            entity.setClaimId(review.claimId());
            entity.setClaimType(review.claimType().name());
            entity.setClaimIndex(review.claimIndex());
            entity.setClaimText(review.text());
            entity.setClaimTextSha256(
                    AgentToolHashing.sha256(review.text())
            );
            entity.setReasonCode(review.reasonCode());
            entity.setQuestion(QUESTION);
            entity.setOptionsJson(optionsJson);
            entity.setStatus(HumanConfirmationStatus.PENDING.name());
            entity.setVersion(1);
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            if (mapper.insert(entity) != 1 || entity.getId() == null) {
                throw new IllegalStateException("无法持久化人工确认");
            }
        }
        return pending.size();
    }

    public void cancelPending(Long runId, LocalDateTime now) {
        mapper.cancelPendingByRun(runId, now);
    }

    /**
     * FACT_CHECK 第二次执行时只从服务端回答记录构造工具输入。
     */
    public List<EvidenceFactCheckModels.Confirmation> answeredConfirmations(
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        if (run == null
                || step == null
                || !AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                run.getWorkflowVersion()
        )
                || !run.getId().equals(step.getRunId())
                || !AgentStepType.FACT_CHECK.name().equals(
                step.getStepType()
        )) {
            throw new IllegalStateException("只有 A4 事实检查可以读取人工确认");
        }
        List<HumanConfirmationEntity> rows = mapper.findByRunAndStep(
                run.getId(),
                step.getId()
        );
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Long assessmentArtifactId = rows.get(0).getAssessmentArtifactId();
        return rows.stream()
                .map(row -> toToolConfirmation(
                        run,
                        step,
                        assessmentArtifactId,
                        row
                ))
                .toList();
    }

    private EvidenceFactCheckModels.Confirmation toToolConfirmation(
            AgentRunEntity run,
            AgentStepEntity step,
            Long assessmentArtifactId,
            HumanConfirmationEntity row
    ) {
        if (!run.getId().equals(row.getRunId())
                || !step.getId().equals(row.getStepId())
                || !run.getOwnerUsername().equals(row.getOwnerUsername())
                || !assessmentArtifactId.equals(
                row.getAssessmentArtifactId()
        )
                || !HumanConfirmationStatus.ANSWERED.name().equals(
                row.getStatus()
        )
                || row.getVersion() == null
                || row.getVersion() < 2
                || row.getAnswerJson() == null
                || row.getAnsweredBy() == null
                || !run.getOwnerUsername().equals(row.getAnsweredBy())
                || row.getAnsweredTime() == null) {
            throw new IllegalStateException("人工确认回答状态或归属不一致");
        }
        HumanConfirmationAnswerPayload answer =
                jsonCodec.readAnswer(row.getAnswerJson());
        if (answer.submittedVersion() == null
                || answer.submittedVersion() + 1 != row.getVersion()
                || answer.decision() == null
                || !row.getClaimId().equals(answer.claimId())
                || !row.getClaimText().equals(answer.attestedText())
                || !row.getClaimTextSha256().equals(
                answer.attestedTextSha256()
        )) {
            throw new IllegalStateException("人工确认答案与冻结 Claim 不一致");
        }
        return new EvidenceFactCheckModels.Confirmation(
                row.getId(),
                row.getVersion(),
                row.getClaimId(),
                answer.decision(),
                row.getClaimText(),
                row.getClaimTextSha256()
        );
    }
}
