package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.confirmation.HumanConfirmationJsonCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.dto.HumanConfirmationAnswerRequest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HumanConfirmationServiceTest {
    @Mock
    private AgentRunMapper runMapper;
    @Mock
    private HumanConfirmationMapper confirmationMapper;
    @Mock
    private HumanConfirmationResumeService resumeService;

    private HumanConfirmationJsonCodec codec;
    private HumanConfirmationService service;
    private AgentRunEntity run;
    private HumanConfirmationEntity confirmation;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        codec = new HumanConfirmationJsonCodec(
                new ObjectMapper().findAndRegisterModules()
        );
        service = new HumanConfirmationService(
                runMapper,
                confirmationMapper,
                codec,
                resumeService
        );
        now = LocalDateTime.of(2026, 7, 30, 10, 0);
        run = new AgentRunEntity();
        run.setId(11L);
        run.setAiJobId(21L);
        run.setOwnerUsername("alice");
        run.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        run.setStatus(AgentRunStatus.WAITING_HUMAN.name());
        confirmation = pendingConfirmation();
    }

    @Test
    void shouldListOnlyOwnedConfirmationsWithServerOptions() {
        when(runMapper.findOwned(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByRun(11L, "alice"))
                .thenReturn(List.of(confirmation));

        var response = service.list(11L, "alice");

        assertThat(response.runStatus())
                .isEqualTo(AgentRunStatus.WAITING_HUMAN.name());
        assertThat(response.confirmations()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(41L);
            assertThat(item.claimText()).isEqualTo("使用 Kafka 构建消息链路");
            assertThat(item.options()).containsExactly(
                    EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                    EvidenceFactCheckModels.ConfirmationDecision.REMOVE
            );
            assertThat(item.decision()).isNull();
            assertThat(item.version()).isEqualTo(1);
        });
    }

    @Test
    void shouldAnswerFromCanonicalRowAndKeepWaitingWhenClaimsRemain() {
        stubPendingAnswer();
        when(resumeService.resumeIfReady(11L, "alice")).thenReturn(
                new HumanConfirmationResumeService.ResumeOutcome(
                        true,
                        true,
                        false,
                        false,
                        21L
                )
        );
        var request = request(
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
        );

        var response = service.answer(11L, 41L, request, "alice");

        assertThat(response.runResumed()).isFalse();
        assertThat(response.runStatus())
                .isEqualTo(AgentRunStatus.WAITING_HUMAN.name());
        assertThat(response.confirmation().status())
                .isEqualTo(HumanConfirmationStatus.ANSWERED.name());
        assertThat(response.confirmation().version()).isEqualTo(2);
        assertThat(response.confirmation().decision())
                .isEqualTo(
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
                );
        verify(confirmationMapper).answerPending(
                41L,
                11L,
                "alice",
                31L,
                1,
                codec.writeAnswer(new HumanConfirmationAnswerPayload(
                        1,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                        confirmation.getClaimId(),
                        confirmation.getClaimText(),
                        confirmation.getClaimTextSha256()
                )),
                now
        );
    }

    @Test
    void shouldResumeRunOnlyWhenThisWasTheLastAnswer() {
        stubPendingAnswer();
        when(resumeService.resumeIfReady(11L, "alice")).thenReturn(
                new HumanConfirmationResumeService.ResumeOutcome(
                        true,
                        true,
                        true,
                        true,
                        21L
                )
        );

        var response = service.answer(
                11L,
                41L,
                request(EvidenceFactCheckModels.ConfirmationDecision.REMOVE),
                "alice"
        );

        assertThat(response.runResumed()).isTrue();
        assertThat(response.runStatus())
                .isEqualTo(AgentRunStatus.RUNNING.name());
        assertThat(response.confirmation().decision())
                .isEqualTo(
                        EvidenceFactCheckModels.ConfirmationDecision.REMOVE
                );
    }

    @Test
    void sameSubmittedVersionAndDecisionMustBeIdempotentAfterResume() {
        run.setStatus(AgentRunStatus.RUNNING.name());
        markAnswered(
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
        );
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByIdForUpdate(
                11L,
                41L,
                "alice"
        )).thenReturn(confirmation);

        var response = service.answer(
                11L,
                41L,
                request(EvidenceFactCheckModels.ConfirmationDecision.CONFIRM),
                "alice"
        );

        assertThat(response.runStatus())
                .isEqualTo(AgentRunStatus.RUNNING.name());
        assertThat(response.runResumed()).isFalse();
        verify(confirmationMapper, never()).answerPending(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                anyString(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt(),
                anyString(),
                org.mockito.ArgumentMatchers.any()
        );
        verify(resumeService, never()).resumeIfReady(11L, "alice");
    }

    @Test
    void duplicateWithDifferentDecisionMustConflictWithoutMutation() {
        markAnswered(
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
        );
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByIdForUpdate(
                11L,
                41L,
                "alice"
        )).thenReturn(confirmation);

        assertThatThrownBy(() -> service.answer(
                11L,
                41L,
                request(EvidenceFactCheckModels.ConfirmationDecision.REMOVE),
                "alice"
        )).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode())
                        .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
        );
        verify(resumeService, never()).resumeIfReady(11L, "alice");
    }

    @Test
    void stalePendingVersionMustConflictBeforeWriting() {
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByIdForUpdate(
                11L,
                41L,
                "alice"
        )).thenReturn(confirmation);

        assertThatThrownBy(() -> service.answer(
                11L,
                41L,
                new HumanConfirmationAnswerRequest(
                        2,
                        EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
                ),
                "alice"
        )).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode())
                        .isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT)
        );
        verify(confirmationMapper, never()).currentDatabaseTime();
    }

    @Test
    void missingOrUnownedConfirmationMustUseTheSameNotFoundResult() {
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByIdForUpdate(
                11L,
                99L,
                "alice"
        )).thenReturn(null);

        assertThatThrownBy(() -> service.answer(
                11L,
                99L,
                request(EvidenceFactCheckModels.ConfirmationDecision.CONFIRM),
                "alice"
        )).isInstanceOfSatisfying(BusinessException.class, exception -> {
            assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
            assertThat(exception.getMessage()).isEqualTo("人工确认项不存在");
        });
    }

    private void stubPendingAnswer() {
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(confirmationMapper.findOwnedByIdForUpdate(
                11L,
                41L,
                "alice"
        )).thenReturn(confirmation);
        when(confirmationMapper.currentDatabaseTime()).thenReturn(now);
        when(confirmationMapper.answerPending(
                org.mockito.ArgumentMatchers.eq(41L),
                org.mockito.ArgumentMatchers.eq(11L),
                org.mockito.ArgumentMatchers.eq("alice"),
                org.mockito.ArgumentMatchers.eq(31L),
                org.mockito.ArgumentMatchers.eq(1),
                anyString(),
                org.mockito.ArgumentMatchers.eq(now)
        )).thenReturn(1);
    }

    private void markAnswered(
            EvidenceFactCheckModels.ConfirmationDecision decision
    ) {
        confirmation.setAnswerJson(codec.writeAnswer(
                new HumanConfirmationAnswerPayload(
                        1,
                        decision,
                        confirmation.getClaimId(),
                        confirmation.getClaimText(),
                        confirmation.getClaimTextSha256()
                )
        ));
        confirmation.setStatus(HumanConfirmationStatus.ANSWERED.name());
        confirmation.setVersion(2);
        confirmation.setAnsweredBy("alice");
        confirmation.setAnsweredTime(now);
        confirmation.setUpdateTime(now);
    }

    private HumanConfirmationAnswerRequest request(
            EvidenceFactCheckModels.ConfirmationDecision decision
    ) {
        return new HumanConfirmationAnswerRequest(1, decision);
    }

    private HumanConfirmationEntity pendingConfirmation() {
        HumanConfirmationEntity entity = new HumanConfirmationEntity();
        entity.setId(41L);
        entity.setRunId(11L);
        entity.setStepId(17L);
        entity.setAssessmentArtifactId(31L);
        entity.setOwnerUsername("alice");
        entity.setClaimId("claim_" + "a".repeat(64));
        entity.setClaimType(EvidenceFactCheckModels.ClaimType.SUMMARY.name());
        entity.setClaimIndex(0);
        entity.setClaimText("使用 Kafka 构建消息链路");
        entity.setClaimTextSha256("b".repeat(64));
        entity.setReasonCode("NO_SINGLE_EVIDENCE_COVERS_CLAIM");
        entity.setQuestion("是否确认？");
        entity.setOptionsJson(codec.writeOptions(List.of(
                EvidenceFactCheckModels.ConfirmationDecision.CONFIRM,
                EvidenceFactCheckModels.ConfirmationDecision.REMOVE
        )));
        entity.setStatus(HumanConfirmationStatus.PENDING.name());
        entity.setVersion(1);
        entity.setCreateTime(now.minusMinutes(2));
        entity.setUpdateTime(now.minusMinutes(2));
        return entity;
    }
}
