package com.resumeai.agent.service.input;

import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.mapper.AgentRunInputMapper;
import com.resumeai.aijob.entity.AiJobEntity;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentRunInputServiceTest {
    private AgentRunInputMapper mapper;
    private ResumeService resumeService;
    private AgentRunInputService service;

    @BeforeEach
    void setUp() {
        mapper = mock(AgentRunInputMapper.class);
        resumeService = mock(ResumeService.class);
        service = new AgentRunInputService(
                mapper,
                resumeService,
                new ContentVersionFactory()
        );
    }

    @Test
    void shouldFreezeResumeAndJdContentVersionsForRun() {
        AiJobEntity job = job();
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(resume(
                        ResumeStatus.PARSED,
                        "Java Spring Boot",
                        job.getResumeVersionTime().plusNanos(999_999)
                )));
        when(mapper.insert((AgentRunInputEntity) any())).thenReturn(1);
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 13, 0);

        AgentRunInputEntity result = service.create(job, 301L, now);

        assertThat(result.getRunId()).isEqualTo(301L);
        assertThat(result.getResumeContentVersion()).startsWith("rv_").hasSize(67);
        assertThat(result.getResumeTextSha256()).hasSize(64);
        assertThat(result.getJdContentVersion()).startsWith("jdv_").hasSize(68);
        assertThat(result.getJdTextSha256()).hasSize(64);
        assertThat(result.getExtractionVersion())
                .isEqualTo(AgentRunInputService.EXTRACTION_VERSION);
        assertThat(result.getCreateTime()).isEqualTo(now);

        ArgumentCaptor<AgentRunInputEntity> captor =
                ArgumentCaptor.forClass(AgentRunInputEntity.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue()).usingRecursiveComparison().isEqualTo(result);
    }

    @Test
    void shouldRejectChangedResumeBeforeWritingInput() {
        AiJobEntity job = job();
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(resume(
                        ResumeStatus.PARSED,
                        "changed",
                        job.getResumeVersionTime().plusSeconds(1)
                )));

        assertBusinessError(
                () -> service.create(job, 301L, LocalDateTime.now()),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );
        verify(mapper, never()).insert((AgentRunInputEntity) any());
    }

    @Test
    void shouldRejectChangedTextEvenWhenDatabaseTimeHasSecondPrecision() {
        AiJobEntity job = job();
        String expectedVersion = new ContentVersionFactory()
                .resume("Java Spring Boot")
                .value();
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(resume(
                        ResumeStatus.PARSED,
                        "changed in the same second",
                        job.getResumeVersionTime().plusNanos(999_999)
                )));

        assertBusinessError(
                () -> service.create(
                        job,
                        301L,
                        LocalDateTime.now(),
                        expectedVersion
                ),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );
        verify(mapper, never()).insert((AgentRunInputEntity) any());
    }

    @Test
    void shouldRejectUnparsedResumeBeforeWritingInput() {
        AiJobEntity job = job();
        when(resumeService.findById(7L, "alice"))
                .thenReturn(Optional.of(resume(
                        ResumeStatus.PROCESSING,
                        null,
                        job.getResumeVersionTime()
                )));

        assertBusinessError(
                () -> service.create(job, 301L, LocalDateTime.now()),
                ErrorCode.RESOURCE_STATE_CONFLICT
        );
        verify(mapper, never()).insert((AgentRunInputEntity) any());
    }

    @Test
    void shouldRequireExistingFrozenInput() {
        AgentRunInputEntity input = new AgentRunInputEntity();
        input.setRunId(301L);
        when(mapper.findByRunId(301L)).thenReturn(input);

        assertThat(service.require(301L)).isSameAs(input);
        assertThatThrownBy(() -> service.require(302L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("缺少不可变输入");
    }

    private AiJobEntity job() {
        AiJobEntity job = new AiJobEntity();
        job.setId(88L);
        job.setOwnerUsername("alice");
        job.setResumeId(7L);
        job.setResumeVersionTime(LocalDateTime.of(2026, 7, 28, 10, 0));
        job.setJobDescription(" Java   后端 ");
        return job;
    }

    private ResumeDetail resume(
            ResumeStatus status,
            String text,
            LocalDateTime updatedAt
    ) {
        return new ResumeDetail(
                7L,
                "resume.pdf",
                "stored.pdf",
                text,
                "{}",
                status,
                null,
                updatedAt.minusMinutes(1),
                updatedAt
        );
    }

    private void assertBusinessError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(expected)
                );
    }
}
