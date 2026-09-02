package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.confirmation.HumanConfirmationJsonCodec;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.dto.HumanConfirmationAnswerRequest;
import com.resumeai.agent.dto.HumanConfirmationAnswerResponse;
import com.resumeai.agent.dto.HumanConfirmationListResponse;
import com.resumeai.agent.dto.HumanConfirmationResponse;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.HumanConfirmationAnswerPayload;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** A4 人工确认的归属查询、乐观版本回答和幂等语义。 */
@Service
@RequiredArgsConstructor
public class HumanConfirmationService {
    private static final List<
            EvidenceFactCheckModels.ConfirmationDecision> FIXED_OPTIONS =
            List.of(
                    EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                    EvidenceFactCheckModels.ConfirmationDecision.REMOVE
            );

    private final AgentRunMapper runMapper;
    private final HumanConfirmationMapper confirmationMapper;
    private final HumanConfirmationJsonCodec jsonCodec;
    private final HumanConfirmationResumeService resumeService;

    @Transactional(readOnly = true)
    public HumanConfirmationListResponse list(Long runId, String username) {
        AgentRunEntity run = requireOwned(runId, username, false);
        List<HumanConfirmationResponse> confirmations =
                confirmationMapper.findOwnedByRun(runId, username).stream()
                        .map(this::toResponse)
                        .toList();
        return new HumanConfirmationListResponse(
                runId,
                run.getStatus(),
                confirmations
        );
    }

    @Transactional
    public HumanConfirmationAnswerResponse answer(
            Long runId,
            Long confirmationId,
            HumanConfirmationAnswerRequest request,
            String username
    ) {
        AgentRunEntity run = requireOwned(runId, username, true);
        HumanConfirmationEntity confirmation =
                confirmationMapper.findOwnedByIdForUpdate(
                        runId,
                        confirmationId,
                        username
                );
        if (confirmation == null) {
            throw notFound();
        }
        if (HumanConfirmationStatus.ANSWERED.name().equals(
                confirmation.getStatus()
        )) {
            requireSameIdempotentAnswer(confirmation, request, username);
            return new HumanConfirmationAnswerResponse(
                    toResponse(confirmation),
                    run.getStatus(),
                    false
            );
        }
        if (!AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION.equals(
                run.getWorkflowVersion()
        )
                || !AgentRunStatus.WAITING_HUMAN.name().equals(
                run.getStatus()
        )
                || !HumanConfirmationStatus.PENDING.name().equals(
                confirmation.getStatus()
        )) {
            throw conflict("该确认项当前不能回答");
        }
        if (!Objects.equals(
                request.confirmationVersion(),
                confirmation.getVersion()
        )) {
            throw conflict("确认项版本已变化，请刷新后重试");
        }

        HumanConfirmationAnswerPayload answer =
                new HumanConfirmationAnswerPayload(
                        request.confirmationVersion(),
                        request.decision(),
                        confirmation.getClaimId(),
                        confirmation.getClaimText(),
                        confirmation.getClaimTextSha256()
                );
        String answerJson = jsonCodec.writeAnswer(answer);
        LocalDateTime now = confirmationMapper.currentDatabaseTime();
        if (now == null) {
            throw new IllegalStateException("无法读取数据库权威时钟");
        }
        if (confirmationMapper.answerPending(
                confirmation.getId(),
                runId,
                username,
                confirmation.getAssessmentArtifactId(),
                request.confirmationVersion(),
                answerJson,
                now
        ) != 1) {
            throw conflict("确认项版本已变化，请刷新后重试");
        }
        confirmation.setAnswerJson(answerJson);
        confirmation.setStatus(HumanConfirmationStatus.ANSWERED.name());
        confirmation.setVersion(request.confirmationVersion() + 1);
        confirmation.setAnsweredBy(username);
        confirmation.setAnsweredTime(now);
        confirmation.setUpdateTime(now);

        HumanConfirmationResumeService.ResumeOutcome outcome =
                resumeService.resumeIfReady(runId, username);
        if (!outcome.found() || !outcome.waiting()) {
            throw new IllegalStateException("人工确认恢复上下文已经变化");
        }
        String runStatus = outcome.resumed()
                ? AgentRunStatus.RUNNING.name()
                : AgentRunStatus.WAITING_HUMAN.name();
        return new HumanConfirmationAnswerResponse(
                toResponse(confirmation),
                runStatus,
                outcome.resumed()
        );
    }

    private AgentRunEntity requireOwned(
            Long runId,
            String username,
            boolean forUpdate
    ) {
        AgentRunEntity run = forUpdate
                ? runMapper.findOwnedForUpdate(runId, username)
                : runMapper.findOwned(runId, username);
        if (run == null) {
            throw notFound();
        }
        return run;
    }

    private void requireSameIdempotentAnswer(
            HumanConfirmationEntity confirmation,
            HumanConfirmationAnswerRequest request,
            String username
    ) {
        if (!username.equals(confirmation.getAnsweredBy())) {
            throw new IllegalStateException("已回答确认项缺少服务端审计数据");
        }
        HumanConfirmationAnswerPayload stored =
                readVerifiedAnswer(confirmation);
        if (!Objects.equals(
                stored.submittedVersion(),
                request.confirmationVersion()
        ) || stored.decision() != request.decision()
                || !confirmation.getClaimId().equals(stored.claimId())
                || !confirmation.getClaimText().equals(stored.attestedText())
                || !confirmation.getClaimTextSha256().equals(
                stored.attestedTextSha256()
        )) {
            throw conflict("该确认项已经使用另一版本或决定回答");
        }
    }

    private HumanConfirmationResponse toResponse(
            HumanConfirmationEntity entity
    ) {
        List<EvidenceFactCheckModels.ConfirmationDecision> options =
                jsonCodec.readOptions(entity.getOptionsJson());
        if (!FIXED_OPTIONS.equals(options)
                || entity.getClaimIndex() == null
                || entity.getVersion() == null) {
            throw new IllegalStateException("人工确认记录不符合服务端协议");
        }
        EvidenceFactCheckModels.ConfirmationDecision decision = null;
        if (HumanConfirmationStatus.ANSWERED.name().equals(entity.getStatus())) {
            decision = readVerifiedAnswer(entity).decision();
        }
        return new HumanConfirmationResponse(
                entity.getId(),
                entity.getRunId(),
                entity.getStepId(),
                entity.getAssessmentArtifactId(),
                entity.getClaimId(),
                entity.getClaimType(),
                entity.getClaimIndex(),
                entity.getClaimText(),
                entity.getClaimTextSha256(),
                entity.getReasonCode(),
                entity.getQuestion(),
                options,
                entity.getStatus(),
                entity.getVersion(),
                decision,
                entity.getAnsweredTime(),
                entity.getCreateTime(),
                entity.getUpdateTime()
        );
    }

    private HumanConfirmationAnswerPayload readVerifiedAnswer(
            HumanConfirmationEntity entity
    ) {
        if (entity.getAnswerJson() == null
                || entity.getVersion() == null
                || entity.getAnsweredBy() == null
                || !entity.getOwnerUsername().equals(entity.getAnsweredBy())
                || entity.getAnsweredTime() == null) {
            throw new IllegalStateException("已回答确认项缺少服务端审计数据");
        }
        HumanConfirmationAnswerPayload answer =
                jsonCodec.readAnswer(entity.getAnswerJson());
        if (answer.submittedVersion() == null
                || answer.submittedVersion() + 1 != entity.getVersion()
                || answer.decision() == null
                || !entity.getClaimId().equals(answer.claimId())
                || !entity.getClaimText().equals(answer.attestedText())
                || !entity.getClaimTextSha256().equals(
                answer.attestedTextSha256()
        )) {
            throw new IllegalStateException("人工确认答案与冻结 Claim 不一致");
        }
        return answer;
    }

    private BusinessException notFound() {
        return new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                "人工确认项不存在"
        );
    }

    private BusinessException conflict(String message) {
        return new BusinessException(
                ErrorCode.RESOURCE_STATE_CONFLICT,
                message
        );
    }
}
