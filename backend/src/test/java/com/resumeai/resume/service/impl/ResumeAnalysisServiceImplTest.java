package com.resumeai.resume.service.impl;

import com.resumeai.analysisclient.AnalysisClient;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ApiResponse;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResumeAnalysisServiceImplTest {
    private ResumeService resumeService;
    private AnalysisClient analysisClient;
    private ResumeCacheService cacheService;
    private ResumeAnalysisServiceImpl service;

    @BeforeEach
    void setUp() {
        resumeService = mock(ResumeService.class);
        analysisClient = mock(AnalysisClient.class);
        cacheService = mock(ResumeCacheService.class);
        service = new ResumeAnalysisServiceImpl(resumeService, analysisClient, cacheService);
    }

    @Test
    void shouldReturnCachedOptimizationWithoutCallingAiAgain() {
        ResumeDetail resume = resume();
        AnalysisModels.ResumeOptimization cached = optimization();
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.of(cached));

        assertThat(service.optimize(42L, "Java Redis", "alice"))
                .isEqualTo(cached);

        verify(analysisClient, never()).optimize(any());
    }

    @Test
    void shouldNotCacheLocalDemoResultOnCacheMiss() {
        ResumeDetail resume = resume();
        AnalysisModels.ResumeOptimization result = optimization();
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.empty());
        when(analysisClient.optimize(any())).thenReturn(ApiResponse.ok(result));

        assertThat(service.optimize(42L, "Java Redis", "alice"))
                .isEqualTo(result);

        verify(cacheService, never()).putOptimization(
                any(), any(), any(), any(), any()
        );
    }

    @Test
    void shouldCacheDeepSeekResultOnCacheMiss() {
        ResumeDetail resume = resume();
        AnalysisModels.ResumeOptimization result = optimization("DEEPSEEK");
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.of(resume));
        when(cacheService.getOptimization("alice", 42L, resume.updatedAt(), "Java Redis"))
                .thenReturn(Optional.empty());
        when(analysisClient.optimize(any())).thenReturn(ApiResponse.ok(result));

        assertThat(service.optimize(42L, "Java Redis", "alice")).isEqualTo(result);

        verify(cacheService).putOptimization(
                "alice",
                42L,
                resume.updatedAt(),
                "Java Redis",
                result
        );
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

    private AnalysisModels.ResumeOptimization optimization() {
        return optimization("LOCAL_DEMO");
    }

    private AnalysisModels.ResumeOptimization optimization(String source) {
        return new AnalysisModels.ResumeOptimization(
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
