package com.resumeai.agent.service.confirmation;

import com.resumeai.agent.service.messaging.AgentJobDispatchService;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.model.HumanConfirmationStatus;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HumanConfirmationResumeServiceTest {
    @Mock
    private AgentRunMapper runMapper;
    @Mock
    private AgentStepMapper stepMapper;
    @Mock
    private HumanConfirmationMapper confirmationMapper;
    @Mock
    private AgentRunPolicyMapper runPolicyMapper;
    @Mock
    private AiJobMapper aiJobMapper;
    @Mock
    private AgentJobDispatchService dispatchService;

    private HumanConfirmationResumeService service;
    private AgentRunEntity run;
    private AgentStepEntity step;
    private LocalDateTime waitStartedAt;
    private LocalDateTime databaseNow;

    @BeforeEach
    void setUp() {
        service = new HumanConfirmationResumeService(
                runMapper,
                stepMapper,
                confirmationMapper,
                runPolicyMapper,
                aiJobMapper,
                dispatchService
        );
        waitStartedAt = LocalDateTime.of(2026, 7, 30, 9, 0);
        databaseNow = waitStartedAt.plusMinutes(12);
        run = new AgentRunEntity();
        run.setId(11L);
        run.setAiJobId(21L);
        run.setOwnerUsername("alice");
        run.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        run.setStatus(AgentRunStatus.WAITING_HUMAN.name());
        run.setCheckpointStepNo(6);
        run.setDispatchVersion(4);
        run.setVersion(4);
        step = new AgentStepEntity();
        step.setId(17L);
        step.setRunId(11L);
        step.setStepNo(7);
        step.setStepType(AgentStepType.FACT_CHECK.name());
        step.setStatus(AgentStepStatus.WAITING_HUMAN.name());
        step.setOutputArtifactId(31L);
    }

    @Test
    void shouldResumeAllThreeLayersAndPublishOnlyAfterReady() {
        stubWaitingContext(List.of(
                confirmation(41L, HumanConfirmationStatus.ANSWERED),
                confirmation(42L, HumanConfirmationStatus.ANSWERED)
        ));
        when(runPolicyMapper.extendDeadlineForHumanWait(
                11L,
                waitStartedAt,
                databaseNow
        )).thenReturn(1);
        when(stepMapper.resumeWaitingHuman(
                17L,
                11L,
                31L,
                databaseNow
        )).thenReturn(1);
        when(runMapper.resumeWaitingHuman(
                11L,
                "alice",
                6,
                databaseNow
        )).thenReturn(1);
        when(aiJobMapper.resumeWaitingHuman(
                21L,
                "alice",
                databaseNow
        )).thenReturn(1);
        when(stepMapper.currentDatabaseTime()).thenReturn(databaseNow);

        var outcome = service.resumeIfReady(11L, "alice");

        assertThat(outcome.found()).isTrue();
        assertThat(outcome.waiting()).isTrue();
        assertThat(outcome.ready()).isTrue();
        assertThat(outcome.resumed()).isTrue();
        assertThat(outcome.aiJobId()).isEqualTo(21L);
        verify(dispatchService).request(21L, 11L, 5);
    }

    @Test
    void shouldKeepAllLayersWaitingWhileAnyClaimIsPending() {
        stubWaitingContext(List.of(
                confirmation(41L, HumanConfirmationStatus.ANSWERED),
                confirmation(42L, HumanConfirmationStatus.PENDING)
        ));

        var outcome = service.resumeIfReady(11L, "alice");

        assertThat(outcome.ready()).isFalse();
        assertThat(outcome.resumed()).isFalse();
        verify(runPolicyMapper, never()).extendDeadlineForHumanWait(
                11L,
                waitStartedAt,
                databaseNow
        );
        verify(dispatchService, never()).request(anyLong(), anyLong(), any());
    }

    @Test
    void shouldRejectAssessmentVersionMismatchBeforeAnyResumeWrite() {
        HumanConfirmationEntity mismatched =
                confirmation(41L, HumanConfirmationStatus.ANSWERED);
        mismatched.setAssessmentArtifactId(99L);
        stubWaitingContext(List.of(mismatched));

        assertThatThrownBy(() -> service.resumeIfReady(11L, "alice"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("评估版本不一致");
        verify(runPolicyMapper, never()).extendDeadlineForHumanWait(
                anyLong(),
                any(),
                any()
        );
    }

    @Test
    void shouldReturnNotFoundWithoutRevealingAnotherUsersRun() {
        when(runMapper.findOwnedForUpdate(11L, "mallory")).thenReturn(null);

        var outcome = service.resumeIfReady(11L, "mallory");

        assertThat(outcome.found()).isFalse();
        assertThat(outcome.aiJobId()).isNull();
        verify(stepMapper, never()).findWaitingHumanForUpdate(anyLong());
    }

    private void stubWaitingContext(
            List<HumanConfirmationEntity> confirmations
    ) {
        when(runMapper.findOwnedForUpdate(11L, "alice")).thenReturn(run);
        when(stepMapper.findWaitingHumanForUpdate(11L)).thenReturn(step);
        when(confirmationMapper.findByRunAndStepForUpdate(11L, 17L))
                .thenReturn(confirmations);
    }

    private HumanConfirmationEntity confirmation(
            Long id,
            HumanConfirmationStatus status
    ) {
        HumanConfirmationEntity entity = new HumanConfirmationEntity();
        entity.setId(id);
        entity.setRunId(11L);
        entity.setStepId(17L);
        entity.setAssessmentArtifactId(31L);
        entity.setOwnerUsername("alice");
        entity.setStatus(status.name());
        entity.setCreateTime(waitStartedAt);
        return entity;
    }
}
