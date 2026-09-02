package com.resumeai.aijob.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.service.messaging.AgentJobDispatchService;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobStatus;
import com.resumeai.aijob.model.AiJobType;
import com.resumeai.aijob.service.AiJobFingerprint;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiJobServiceImplTest {
    private AiJobMapper mapper;
    private ResumeService resumeService;
    private AgentRunService agentRunService;
    private AgentJobDispatchService dispatchService;
    private AiJobServiceImpl service;

    @BeforeEach
    void setUp() {
        mapper = mock(AiJobMapper.class);
        resumeService = mock(ResumeService.class);
        agentRunService = mock(AgentRunService.class);
        dispatchService = mock(AgentJobDispatchService.class);
        when(agentRunService.ensureCreated(any(), any())).thenReturn(run(0));
        AiJobProperties properties = new AiJobProperties();
        service = new AiJobServiceImpl(
                mapper,
                resumeService,
                new AiJobFingerprint(),
                properties,
                new AgentRuntimeProperties(),
                new ContentVersionFactory(),
                agentRunService,
                dispatchService,
                new ObjectMapper().findAndRegisterModules()
        );
    }

    @Test
    void shouldCreateOnePendingJobAndPublishReadyEvent() {
        when(resumeService.findById(7L, "alice")).thenReturn(Optional.of(resume()));
        when(mapper.selectOne(any())).thenReturn(null);
        doAnswer(invocation -> {
            AiJobEntity entity = invocation.getArgument(0);
            entity.setId(101L);
            return 1;
        }).when(mapper).insert((AiJobEntity) any());
        when(agentRunService.findRunIdByAiJobId(101L)).thenReturn(301L);

        var response = service.createResumeOptimization(7L, " Java   后端 ", "alice");

        assertThat(response.id()).isEqualTo(101L);
        assertThat(response.agentRunId()).isEqualTo(301L);
        assertThat(response.status()).isEqualTo(AiJobStatus.PENDING.name());
        ArgumentCaptor<AiJobEntity> jobCaptor =
                ArgumentCaptor.forClass(AiJobEntity.class);
        verify(mapper).insert(jobCaptor.capture());
        assertThat(jobCaptor.getValue().getRequestHash()).hasSize(64);
        verify(agentRunService).ensureCreated(
                any(AiJobEntity.class),
                eq("rv_" + new ContentVersionFactory()
                        .sha256(resume().extractedText()))
        );
        verify(dispatchService).request(101L, 301L, 0);
    }

    @Test
    void shouldReuseExistingPendingJobForEquivalentRequest() {
        when(resumeService.findById(7L, "alice")).thenReturn(Optional.of(resume()));
        AiJobEntity existing = job(AiJobStatus.PENDING);
        when(mapper.selectOne(any())).thenReturn(existing);

        var response = service.createResumeOptimization(7L, "Java 后端", "alice");

        assertThat(response.id()).isEqualTo(existing.getId());
        verify(mapper, never()).insert(any(AiJobEntity.class));
        verify(agentRunService).ensureCreated(
                existing,
                "rv_" + new ContentVersionFactory()
                        .sha256(resume().extractedText())
        );
        verify(dispatchService).request(existing.getId(), 301L, 0);
    }

    @Test
    void shouldReuseContentVersionWhenOnlyDatabaseUpdateTimeChanges() {
        ResumeDetail original = resume();
        ResumeDetail touched = new ResumeDetail(
                original.id(),
                original.originalFilename(),
                original.storedFilename(),
                original.extractedText(),
                original.parsedProfile(),
                original.status(),
                original.errorMessage(),
                original.createdAt(),
                original.updatedAt().plusMinutes(5)
        );
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(original), Optional.of(touched));
        AiJobEntity existing = job(AiJobStatus.SUCCEEDED);
        when(mapper.selectOne(any())).thenReturn(null, existing);
        doAnswer(invocation -> {
            AiJobEntity entity = invocation.getArgument(0);
            entity.setId(101L);
            existing.setRequestHash(entity.getRequestHash());
            return 1;
        }).when(mapper).insert((AiJobEntity) any());

        service.createResumeOptimization(7L, "Java 后端", "alice");
        service.createResumeOptimization(7L, "Java 后端", "alice");

        ArgumentCaptor<AiJobEntity> captor = ArgumentCaptor.forClass(AiJobEntity.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getRequestHash())
                .isEqualTo(existing.getRequestHash());
    }

    @Test
    void shouldRejectReadingAnotherUsersJob() {
        when(mapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.detail(99L, "bob"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void shouldRetryOnlyFailedOwnedJob() {
        AiJobEntity failed = job(AiJobStatus.FAILED);
        AiJobEntity pending = job(AiJobStatus.PENDING);
        pending.setRetryCount(1);
        when(mapper.selectOne(any())).thenReturn(failed, pending);
        when(mapper.resetForRetry(eq(failed.getId()), eq("alice"), any())).thenReturn(1);
        when(agentRunService.resetFailedByJob(failed.getId())).thenReturn(run(1));

        var response = service.retry(failed.getId(), "alice");

        assertThat(response.status()).isEqualTo(AiJobStatus.PENDING.name());
        assertThat(response.retryCount()).isEqualTo(1);
        verify(agentRunService).resetFailedByJob(failed.getId());
        verify(dispatchService).request(failed.getId(), 301L, 1);
    }

    private ResumeDetail resume() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 10, 0);
        return new ResumeDetail(
                7L,
                "resume.pdf",
                "stored.pdf",
                "Java Spring Boot",
                "{}",
                ResumeStatus.PARSED,
                null,
                now,
                now
        );
    }

    private AiJobEntity job(AiJobStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 10, 0);
        AiJobEntity entity = new AiJobEntity();
        entity.setId(88L);
        entity.setOwnerUsername("alice");
        entity.setJobType(AiJobType.RESUME_OPTIMIZATION.name());
        entity.setResumeId(7L);
        entity.setResumeVersionTime(now);
        entity.setRequestHash("a".repeat(64));
        entity.setPromptVersion("resume-optimize-v1");
        entity.setModelName("deepseek-configured");
        entity.setJobDescription("Java 后端");
        entity.setStatus(status.name());
        entity.setRetryCount(0);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        return entity;
    }

    private AgentRunEntity run(int version) {
        AgentRunEntity entity = new AgentRunEntity();
        entity.setId(301L);
        entity.setAiJobId(88L);
        entity.setStatus(AgentRunStatus.CREATED.name());
        entity.setDispatchVersion(version);
        entity.setVersion(version);
        return entity;
    }
}
