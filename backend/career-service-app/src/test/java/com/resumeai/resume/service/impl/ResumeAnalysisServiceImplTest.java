package com.resumeai.resume.service.impl;

import com.resumeai.aiclient.CareerAiGateway;
import com.resumeai.aicontract.AiModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResumeAnalysisServiceImplTest {
    private ResumeService resumeService;
    private CareerAiGateway aiGateway;
    private ResumeCacheService cacheService;
    private ResumeAnalysisServiceImpl service;

    @BeforeEach
    void setUp() {
        resumeService = mock(ResumeService.class);
        aiGateway = mock(CareerAiGateway.class);
        cacheService = mock(ResumeCacheService.class);
        service = new ResumeAnalysisServiceImpl(resumeService, aiGateway, cacheService);
    }

    @Test
    void shouldReturnCachedOptimizationWithoutCallingAiAgain() {
        ResumeDetail resume = resume();
        AiModels.ResumeOptimization cached = optimization();
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.of(cached));

        assertThat(service.optimize(42L, "Java Redis", "alice"))
                .isEqualTo(cached);

        verify(aiGateway, never()).optimize(any(), any());
    }

    @Test
    void shouldNotCacheLocalDemoResultOnCacheMiss() {
        ResumeDetail resume = resume();
        AiModels.ResumeOptimization result = optimization();
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.empty());
        when(aiGateway.optimize(any(), any())).thenReturn(result);

        assertThat(service.optimize(42L, "Java Redis", "alice"))
                .isEqualTo(result);

        verify(cacheService, never()).putOptimization(
                any(), any(), any(), any(), any()
        );
    }

    @Test
    void shouldCacheDeepSeekResultOnCacheMiss() {
        ResumeDetail resume = resume();
        AiModels.ResumeOptimization result = optimization("DEEPSEEK");
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.empty());
        when(aiGateway.optimize(any(), any())).thenReturn(result);

        assertThat(service.optimize(42L, "Java Redis", "alice")).isEqualTo(result);

        verify(cacheService).putOptimization(
                "alice",
                42L,
                resume.updatedAt(),
                "Java Redis",
                result
        );
    }

    @Test
    void shouldPropagateAiFailureWithoutCaching() {
        ResumeDetail resume = resume();
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.empty());
        when(aiGateway.optimize(any(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, "AI 服务暂时不可用"));

        assertThatThrownBy(() -> service.optimize(42L, "Java Redis", "alice"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用");

        verify(cacheService, never()).putOptimization(any(), any(), any(), any(), any());
    }

    private ResumeDetail resume() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 17, 12, 0);
        return new ResumeDetail(
                42L,
                "resume.pdf",
                "42.pdf",
                "Java Spring Boot project",
                "{}",
                ResumeStatus.PARSED,
                null,
                now,
                now
        );
    }

    private AiModels.ResumeOptimization optimization() {
        return optimization("LOCAL_DEMO");
    }

    private AiModels.ResumeOptimization optimization(String source) {
        return new AiModels.ResumeOptimization(
                88,
                List.of("Java"),
                List.of("Redis"),
                "优化摘要",
                List.of("优化亮点"),
                List.of("补充真实数据"),
                source
        );
    }
}
