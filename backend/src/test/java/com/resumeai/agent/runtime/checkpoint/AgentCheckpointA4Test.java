package com.resumeai.agent.runtime.checkpoint;

import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import com.resumeai.agent.service.input.AgentRunInputService;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.AgentStepPolicyMapper;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.ToolArtifactEnvelope;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentCheckpointA4Test {
    private static final String TOKEN =
            "11111111-1111-1111-1111-111111111111";
    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 7, 30, 6, 0);

    private AgentRunMapper runMapper;
    private AgentStepMapper stepMapper;
    private AgentArtifactMapper artifactMapper;
    private AiJobMapper aiJobMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentToolCallPersistenceService toolCallPersistence;
    private HumanConfirmationPersistenceService confirmationPersistence;
    private AgentCheckpointService service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        artifactMapper = mock(AgentArtifactMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        toolCallPersistence = mock(AgentToolCallPersistenceService.class);
        confirmationPersistence =
                mock(HumanConfirmationPersistenceService.class);
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        properties.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        service = new AgentCheckpointService(
                runMapper,
                stepMapper,
                artifactMapper,
                aiJobMapper,
                new FixedAgentWorkflowDefinition(properties),
                new AgentArtifactCodec(objectMapper),
                objectMapper,
                mock(AgentRunInputService.class),
                mock(com.resumeai.agent.service.evidence.ResumeEvidenceService.class),
                mock(AgentPlanningPersistenceService.class),
                toolCallPersistence,
                runPolicyMapper,
                stepPolicyMapper,
                properties,
                confirmationPersistence
        );
    }

    @Test
    void shouldAtomicallyPersistAssessmentAndMoveAllThreeLayersToWaiting() {
        AgentRunEntity run = run();
        AgentStepEntity step = step();
        AiJobEntity job = job();
        stubActiveLease(run, step);
        when(artifactMapper.findLatestByType(
                301L,
                AgentArtifactType.FACT_CHECK_REPORT.name()
        )).thenReturn(null);
        when(artifactMapper.insert(any(AgentArtifactEntity.class)))
                .thenAnswer(invocation -> {
                    AgentArtifactEntity artifact =
                            invocation.getArgument(0);
                    artifact.setId(701L);
                    return 1;
                });
        when(confirmationPersistence.createPending(
                any(),
                any(),
                any(),
                any(),
                any()
        )).thenReturn(2);
        when(stepMapper.markWaitingHuman(
                407L,
                TOKEN,
                "等待用户确认",
                701L,
                125L,
                NOW
        )).thenReturn(1);
        when(stepPolicyMapper.clearLease(407L, NOW)).thenReturn(1);
        when(runMapper.markWaitingHuman(301L, 6, NOW)).thenReturn(1);
        when(aiJobMapper.markWaitingHuman(88L, TOKEN, NOW)).thenReturn(1);

        int created = service.waitForHuman(
                job,
                run,
                step,
                TOKEN,
                output(),
                125L
        );

        assertThat(created).isEqualTo(2);
        ArgumentCaptor<AgentArtifactEntity> artifactCaptor =
                ArgumentCaptor.forClass(AgentArtifactEntity.class);
        verify(artifactMapper).insert(artifactCaptor.capture());
        assertThat(artifactCaptor.getValue().getArtifactVersion()).isEqualTo(1);
        assertThat(artifactCaptor.getValue().getArtifactType())
                .isEqualTo(AgentArtifactType.FACT_CHECK_REPORT.name());
        verify(toolCallPersistence).completeInCheckpoint(any());
        verify(confirmationPersistence).createPending(
                any(),
                any(),
                any(),
                any(),
                org.mockito.ArgumentMatchers.eq(NOW)
        );
        verify(stepMapper).markWaitingHuman(
                407L,
                TOKEN,
                "等待用户确认",
                701L,
                125L,
                NOW
        );
        verify(runMapper).markWaitingHuman(301L, 6, NOW);
        verify(aiJobMapper).markWaitingHuman(88L, TOKEN, NOW);
        verify(runMapper, never()).advanceCheckpoint(
                any(),
                any(Integer.class),
                any(Integer.class),
                any()
        );
        verify(aiJobMapper, never()).touchRunning(any(), any(), any());
    }

    @Test
    void shouldRejectLateWaitingResultBeforeCreatingConfirmations() {
        AgentRunEntity stopped = run();
        stopped.setStatus(AgentRunStatus.WAITING_HUMAN.name());
        when(runMapper.findByIdForUpdate(301L)).thenReturn(stopped);

        assertThatThrownBy(() -> service.waitForHuman(
                job(),
                run(),
                step(),
                TOKEN,
                output(),
                125L
        )).isInstanceOf(AgentExecutionSupersededException.class);
        verifyNoInteractions(confirmationPersistence);
        verify(artifactMapper, never()).insert(
                (AgentArtifactEntity) any()
        );
    }

    private void stubActiveLease(
            AgentRunEntity run,
            AgentStepEntity step
    ) {
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(stepMapper.currentDatabaseTime()).thenReturn(NOW);
        AgentRunPolicyEntity runPolicy = new AgentRunPolicyEntity();
        runPolicy.setRunId(301L);
        runPolicy.setDeadlineAt(NOW.plusMinutes(5));
        runPolicy.setStepTimeoutMs(5_000L);
        when(runPolicyMapper.findByRunIdForUpdate(301L))
                .thenReturn(runPolicy);
        AgentStepPolicyEntity stepPolicy = new AgentStepPolicyEntity();
        stepPolicy.setStepId(407L);
        stepPolicy.setLeaseExpiresTime(NOW.plusSeconds(5));
        when(stepPolicyMapper.findByStepId(407L)).thenReturn(stepPolicy);
    }

    private AgentRunEntity run() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setOwnerUsername("alice");
        run.setWorkflowVersion(
                AgentRuntimeProperties.FACT_HUMAN_WORKFLOW_VERSION
        );
        run.setStatus(AgentRunStatus.RUNNING.name());
        run.setCheckpointStepNo(6);
        run.setTotalSteps(8);
        return run;
    }

    private AgentStepEntity step() {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(407L);
        step.setRunId(301L);
        step.setStepNo(7);
        step.setStepType(AgentStepType.FACT_CHECK.name());
        step.setStatus(AgentStepStatus.RUNNING.name());
        step.setExecutionToken(TOKEN);
        return step;
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setExecutionToken(TOKEN);
        return job;
    }

    private AgentStepOutput output() {
        var report = new EvidenceFactCheckModels.Report(
                false,
                List.of(new EvidenceFactCheckModels.ClaimReview(
                        "claim_" + "a".repeat(64),
                        EvidenceFactCheckModels.ClaimType.SUMMARY,
                        0,
                        "使用 Kafka",
                        EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION,
                        List.of(),
                        null,
                        null,
                        "NO_SINGLE_EVIDENCE_COVERS_CLAIM"
                )),
                new EvidenceFactCheckModels.SafeDraft(
                        "存在尚未确认的候选事实，当前版本未发布无证据改写。",
                        List.of(),
                        List.of(),
                        "FACT_GATED/DEEPSEEK",
                        70,
                        "rv_" + "b".repeat(64),
                        "jdv_" + "c".repeat(64)
                ),
                List.of("singleEvidenceCoverage"),
                "等待确认"
        );
        var contract = AgentToolContracts.EVIDENCE_FACT_CHECKER;
        var envelope = new ToolArtifactEnvelope<>(
                contract.toolName(),
                contract.toolVersion(),
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                List.of(701L, 702L, 703L),
                "d".repeat(64),
                "rv_" + "b".repeat(64),
                "jdv_" + "c".repeat(64),
                report
        );
        return AgentStepOutput.waitingForHuman(
                AgentArtifactType.FACT_CHECK_REPORT,
                envelope,
                "等待用户确认"
        ).withToolCall(901L, 120L, "DETERMINISTIC");
    }
}
