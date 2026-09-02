package com.resumeai.agent.service.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.dto.AgentArtifactResponse;
import com.resumeai.agent.dto.AgentRunDetailResponse;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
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
import com.resumeai.agent.artifact.AgentArtifactCodec;
import com.resumeai.agent.service.planning.AgentPlanningPersistenceService;
import com.resumeai.agent.tool.AgentToolCallPersistenceService;
import com.resumeai.agent.service.workflow.FixedAgentWorkflowDefinition;
import com.resumeai.agent.service.confirmation.HumanConfirmationPersistenceService;
import com.resumeai.agent.planning.PlanningToolPolicyCatalog;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobType;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Run 应用服务的幂等创建、用户隔离、取消和失败重试测试。 */
class AgentRunServiceImplTest {
    private AgentRunMapper runMapper;
    private AgentStepMapper stepMapper;
    private AgentArtifactMapper artifactMapper;
    private AiJobMapper aiJobMapper;
    private AgentArtifactCodec artifactCodec;
    private AgentRunInputService runInputService;
    private AgentPlanningPersistenceService planningPersistence;
    private PlanningToolPolicyCatalog planningCatalog;
    private AgentToolCallPersistenceService toolCallPersistence;
    private AgentStepPolicyMapper stepPolicyMapper;
    private AgentRunPolicyMapper runPolicyMapper;
    private HumanConfirmationPersistenceService humanConfirmationPersistence;
    private AgentRunServiceImpl service;

    @BeforeEach
    void setUp() {
        runMapper = mock(AgentRunMapper.class);
        stepMapper = mock(AgentStepMapper.class);
        artifactMapper = mock(AgentArtifactMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        artifactCodec = mock(AgentArtifactCodec.class);
        runInputService = mock(AgentRunInputService.class);
        planningPersistence = mock(AgentPlanningPersistenceService.class);
        planningCatalog = mock(PlanningToolPolicyCatalog.class);
        toolCallPersistence = mock(AgentToolCallPersistenceService.class);
        stepPolicyMapper = mock(AgentStepPolicyMapper.class);
        runPolicyMapper = mock(AgentRunPolicyMapper.class);
        humanConfirmationPersistence =
                mock(HumanConfirmationPersistenceService.class);
        when(planningCatalog.registryHash()).thenReturn("a".repeat(64));
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        service = new AgentRunServiceImpl(
                runMapper,
                stepMapper,
                artifactMapper,
                aiJobMapper,
                new FixedAgentWorkflowDefinition(properties),
                properties,
                artifactCodec,
                runInputService,
                planningPersistence,
                planningCatalog,
                toolCallPersistence,
                stepPolicyMapper,
                runPolicyMapper,
                humanConfirmationPersistence
        );
    }

    @Test
    void shouldReturnExistingRunWithoutCreatingDuplicateSteps() {
        AiJobEntity job = job();
        AgentRunEntity existing = run(301L, AgentRunStatus.RUNNING);
        when(runMapper.findByAiJobId(88L)).thenReturn(existing);

        AgentRunEntity result = service.ensureCreated(job);

        assertThat(result).isSameAs(existing);
        verify(runMapper, never()).insert((AgentRunEntity) any());
        verifyNoInteractions(stepMapper);
        verifyNoInteractions(runInputService);
    }

    @Test
    void shouldCreateDefaultA4RunWithTwoBootstrapStepsAndFrozenPolicy() {
        AiJobEntity job = job();
        when(runMapper.findByAiJobId(88L)).thenReturn(null);
        doAnswer(invocation -> {
            AgentRunEntity inserted = invocation.getArgument(0);
            inserted.setId(301L);
            return 1;
        }).when(runMapper).insert((AgentRunEntity) any());

        String expectedResumeVersion = "rv_" + "a".repeat(64);
        AgentRunEntity created = service.ensureCreated(
                job,
                expectedResumeVersion
        );

        assertThat(created.getAiJobId()).isEqualTo(88L);
        assertThat(created.getOwnerUsername()).isEqualTo("alice");
        assertThat(created.getResumeId()).isEqualTo(7L);
        assertThat(created.getWorkflowVersion()).isEqualTo("career-fact-human-v4");
        assertThat(created.getStatus()).isEqualTo(AgentRunStatus.CREATED.name());
        assertThat(created.getCheckpointStepNo()).isZero();
        assertThat(created.getTotalSteps()).isEqualTo(8);
        assertThat(created.getGoalText())
                .contains("0123456789ab")
                .doesNotContain(job.getJobDescription());
        verify(runInputService).create(
                eq(job),
                eq(301L),
                any(),
                eq(expectedResumeVersion)
        );

        ArgumentCaptor<AgentStepEntity> stepCaptor =
                ArgumentCaptor.forClass(AgentStepEntity.class);
        verify(stepMapper, times(2)).insert(stepCaptor.capture());
        List<AgentStepEntity> insertedSteps = stepCaptor.getAllValues();
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getRunId)
                .containsOnly(301L);
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getStepNo)
                .containsExactly(1, 2);
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getStepType)
                .containsExactly(
                        AgentStepType.VALIDATE_GOAL.name(),
                        AgentStepType.PLAN.name()
                );
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getStatus)
                .containsOnly(AgentStepStatus.PENDING.name());
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getAttemptCount)
                .containsOnly(0);
        assertThat(insertedSteps)
                .extracting(AgentStepEntity::getInputSummary)
                .allSatisfy(summary -> assertThat(summary)
                        .isNotBlank()
                        .doesNotContain(job.getJobDescription()));
        ArgumentCaptor<AgentPlanningPersistenceService.CreateRunPolicyCommand>
                policyCaptor = ArgumentCaptor.forClass(
                AgentPlanningPersistenceService.CreateRunPolicyCommand.class
        );
        verify(planningPersistence).createRunPolicy(policyCaptor.capture());
        assertThat(policyCaptor.getValue()).satisfies(command -> {
            assertThat(command.runId()).isEqualTo(301L);
            assertThat(command.plannerVersion())
                    .isEqualTo("controlled-planner-v1");
            assertThat(command.policyVersion())
                    .isEqualTo("controlled-policy-v1");
            assertThat(command.toolRegistryHash()).isEqualTo("a".repeat(64));
            assertThat(command.maxSteps()).isEqualTo(8);
            assertThat(command.maxToolCalls()).isEqualTo(8);
            assertThat(command.maxModelCalls()).isEqualTo(2);
            assertThat(command.stepTimeoutMs()).isEqualTo(45_000);
            assertThat(command.stepMaxAttempts()).isEqualTo(2);
        });
    }

    @Test
    void shouldReturnNullWhenJobHasNoAgentRun() {
        when(runMapper.findByAiJobId(88L)).thenReturn(null);

        assertThat(service.findRunIdByAiJobId(88L)).isNull();
    }

    @Test
    void shouldMapOwnedRunAndOrderedStepTimeline() {
        AgentRunEntity run = run(301L, AgentRunStatus.RUNNING);
        run.setCheckpointStepNo(null);
        run.setTotalSteps(null);
        AgentStepEntity step = step(401L, 1, AgentStepStatus.SUCCEEDED);
        step.setAttemptCount(null);
        step.setOutputSummary("目标有效");
        step.setOutputArtifactId(501L);
        step.setLatencyMs(27L);
        when(runMapper.findOwned(301L, "alice")).thenReturn(run);
        when(stepMapper.findByRunId(301L)).thenReturn(List.of(step));

        AgentRunDetailResponse detail = service.detail(301L, "alice");

        assertThat(detail.id()).isEqualTo(301L);
        assertThat(detail.checkpointStepNo()).isZero();
        assertThat(detail.totalSteps()).isZero();
        assertThat(detail.steps()).singleElement().satisfies(result -> {
            assertThat(result.stepNo()).isEqualTo(1);
            assertThat(result.status()).isEqualTo(AgentStepStatus.SUCCEEDED.name());
            assertThat(result.attemptCount()).isZero();
            assertThat(result.outputArtifactId()).isEqualTo(501L);
            assertThat(result.latencyMs()).isEqualTo(27L);
        });
    }

    @Test
    void shouldHideWhetherAnotherUsersRunExists() {
        when(runMapper.findOwned(301L, "bob")).thenReturn(null);

        assertBusinessError(
                () -> service.detail(301L, "bob"),
                ErrorCode.RESOURCE_NOT_FOUND
        );
        verify(stepMapper, never()).findByRunId(any());
    }

    @Test
    void shouldVerifyOwnedArtifactBeforeReturningItsContent() {
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setId(501L);
        artifact.setRunId(301L);
        artifact.setProducerStepId(401L);
        artifact.setArtifactType(AgentArtifactType.GOAL_VALIDATION.name());
        artifact.setArtifactVersion(1);
        artifact.setContentHash("abc");
        JsonNode content = new ObjectMapper().createObjectNode().put("valid", true);
        when(artifactMapper.findOwned(301L, 501L, "alice")).thenReturn(artifact);
        when(artifactCodec.readVerified(artifact)).thenReturn(content);

        AgentArtifactResponse result = service.artifact(301L, 501L, "alice");

        assertThat(result.id()).isEqualTo(501L);
        assertThat(result.producerStepId()).isEqualTo(401L);
        assertThat(result.content()).isSameAs(content);
        verify(artifactCodec).readVerified(artifact);
    }

    @Test
    void shouldReturnNotFoundWithoutHashingAnUnownedArtifact() {
        when(artifactMapper.findOwned(301L, 501L, "bob")).thenReturn(null);

        assertBusinessError(
                () -> service.artifact(301L, 501L, "bob"),
                ErrorCode.RESOURCE_NOT_FOUND
        );
        verifyNoInteractions(artifactCodec);
    }

    @Test
    void shouldCancelRunStepsAndOuterJobAsOneApplicationOperation() {
        AgentRunEntity running = run(301L, AgentRunStatus.RUNNING);
        AgentRunEntity cancelled = run(301L, AgentRunStatus.CANCELLED);
        when(runMapper.findOwned(301L, "alice")).thenReturn(running, cancelled);
        when(runMapper.cancelOwned(eq(301L), eq("alice"), any())).thenReturn(1);
        when(stepMapper.cancelUnfinished(eq(301L), any())).thenReturn(3);
        when(aiJobMapper.markCancelled(eq(88L), any())).thenReturn(1);
        when(stepMapper.findByRunId(301L)).thenReturn(List.of());

        AgentRunDetailResponse result = service.cancel(301L, "alice");

        assertThat(result.status()).isEqualTo(AgentRunStatus.CANCELLED.name());
        verify(runMapper).cancelOwned(eq(301L), eq("alice"), any());
        verify(humanConfirmationPersistence)
                .cancelPending(eq(301L), any());
        verify(stepMapper).cancelUnfinished(eq(301L), any());
        verify(aiJobMapper).markCancelled(eq(88L), any());
    }

    @Test
    void shouldTreatRepeatedCancellationAsIdempotent() {
        AgentRunEntity cancelled = run(301L, AgentRunStatus.CANCELLED);
        when(runMapper.findOwned(301L, "alice")).thenReturn(cancelled);
        when(stepMapper.findByRunId(301L)).thenReturn(List.of());

        AgentRunDetailResponse result = service.cancel(301L, "alice");

        assertThat(result.status()).isEqualTo(AgentRunStatus.CANCELLED.name());
        verify(runMapper, never()).cancelOwned(any(), any(), any());
        verify(stepMapper, never()).cancelUnfinished(any(), any());
        verify(aiJobMapper, never()).markCancelled(any(), any());
    }

    @Test
    void shouldRejectCancellationOfSucceededOrFailedRuns() {
        for (AgentRunStatus status : List.of(
                AgentRunStatus.SUCCEEDED,
                AgentRunStatus.FAILED
        )) {
            when(runMapper.findOwned(301L, "alice")).thenReturn(run(301L, status));

            assertBusinessError(
                    () -> service.cancel(301L, "alice"),
                    ErrorCode.RESOURCE_STATE_CONFLICT
            );
        }
        verify(runMapper, never()).cancelOwned(any(), any(), any());
        verify(stepMapper, never()).cancelUnfinished(any(), any());
        verify(aiJobMapper, never()).markCancelled(any(), any());
    }

    @Test
    void shouldStopCancellationWhenConditionalRunUpdateLosesTheRace() {
        when(runMapper.findOwned(301L, "alice"))
                .thenReturn(run(301L, AgentRunStatus.RUNNING));
        when(runMapper.cancelOwned(eq(301L), eq("alice"), any())).thenReturn(0);

        assertBusinessError(
                () -> service.cancel(301L, "alice"),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );

        verify(stepMapper, never()).cancelUnfinished(any(), any());
        verify(aiJobMapper, never()).markCancelled(any(), any());
    }

    @Test
    void shouldResetOnlyTheFailedStepAndKeepSuccessfulCheckpoints() {
        AgentRunEntity failed = run(301L, AgentRunStatus.FAILED);
        AgentRunEntity reset = run(301L, AgentRunStatus.RUNNING);
        reset.setDispatchVersion(1);
        reset.setVersion(3);
        when(runMapper.findByAiJobId(88L)).thenReturn(failed, reset);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(failed);
        when(stepMapper.resetFailed(eq(301L), any())).thenReturn(1);
        when(runMapper.resetFailedByJob(eq(88L), any())).thenReturn(1);

        AgentRunEntity result = service.resetFailedByJob(88L);

        assertThat(result).isSameAs(reset);
        verify(stepMapper).resetFailed(eq(301L), any());
        verify(runMapper).resetFailedByJob(eq(88L), any());
        verify(stepMapper, never()).cancelUnfinished(any(), any());
    }

    @Test
    void shouldRejectRetryWhenRunIsMissingOrNotFailed() {
        when(runMapper.findByAiJobId(88L)).thenReturn(null);
        assertBusinessError(
                () -> service.resetFailedByJob(88L),
                ErrorCode.RESOURCE_NOT_FOUND
        );

        AgentRunEntity running = run(301L, AgentRunStatus.RUNNING);
        when(runMapper.findByAiJobId(89L)).thenReturn(running);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(running);
        assertBusinessError(
                () -> service.resetFailedByJob(89L),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );

        verify(stepMapper, never()).resetFailed(any(), any());
    }

    @Test
    void shouldRejectRetryWhenThereIsNotExactlyOneFailedStep() {
        AgentRunEntity failed = run(301L, AgentRunStatus.FAILED);
        when(runMapper.findByAiJobId(88L)).thenReturn(failed);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(failed);
        when(stepMapper.resetFailed(eq(301L), any())).thenReturn(0);

        assertBusinessError(
                () -> service.resetFailedByJob(88L),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );

        verify(runMapper, never()).resetFailedByJob(any(), any());
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setOwnerUsername("alice");
        job.setJobType(AiJobType.RESUME_OPTIMIZATION.name());
        job.setResumeId(7L);
        job.setResumeVersionTime(LocalDateTime.of(2026, 7, 28, 8, 0));
        job.setRequestHash("0123456789abcdef");
        job.setJobDescription("这是一段不应出现在摘要中的完整敏感 JD");
        return job;
    }

    private AgentRunEntity run(long id, AgentRunStatus status) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(id);
        run.setAiJobId(88L);
        run.setOwnerUsername("alice");
        run.setResumeId(7L);
        run.setWorkflowVersion(
                AgentRuntimeProperties.EVIDENCE_WORKFLOW_VERSION
        );
        run.setStatus(status.name());
        run.setCheckpointStepNo(2);
        run.setTotalSteps(7);
        return run;
    }

    private AgentStepEntity step(long id, int stepNo, AgentStepStatus status) {
        AgentStepEntity step = new AgentStepEntity();
        step.setId(id);
        step.setRunId(301L);
        step.setStepNo(stepNo);
        step.setStepType(AgentStepType.VALIDATE_GOAL.name());
        step.setStatus(status.name());
        step.setInputSummary("校验目标");
        step.setAttemptCount(1);
        return step;
    }

    private void assertBusinessError(Runnable action, ErrorCode errorCode) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode)
                );
    }
}
