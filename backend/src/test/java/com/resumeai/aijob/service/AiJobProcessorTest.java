package com.resumeai.aijob.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.resume.service.ResumeAnalysisService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiJobProcessorTest {
    @Test void persistsDirectOptimizationResult() {
        AiJobMapper mapper = mock(AiJobMapper.class); ResumeAnalysisService analysis = mock(ResumeAnalysisService.class);
        AiJobEntity job = new AiJobEntity(); job.setId(8L); job.setResumeId(7L); job.setOwnerUsername("alice"); job.setJobDescription("Java");
        java.util.concurrent.atomic.AtomicReference<String> token = new java.util.concurrent.atomic.AtomicReference<>();
        when(mapper.claim(eq(8L), anyString(), any())).thenAnswer(i -> { token.set(i.getArgument(1, String.class)); return 1; });
        when(mapper.selectById(8L)).thenAnswer(i -> { job.setExecutionToken(token.get()); return job; });
        when(analysis.optimize(7L, "Java", "alice")).thenReturn(new AnalysisModels.ResumeOptimization(80, java.util.List.of(), java.util.List.of(), "summary", java.util.List.of(), java.util.List.of(), "DEEPSEEK"));
        when(mapper.markSucceeded(eq(8L), anyString(), anyString(), eq("DEEPSEEK"), anyLong(), any())).thenReturn(1);
        assertThat(new AiJobProcessor(mapper, analysis, new ObjectMapper()).process(8L)).isEqualTo(AiJobProcessOutcome.COMPLETED);
        verify(mapper).markSucceeded(eq(8L), anyString(), anyString(), eq("DEEPSEEK"), anyLong(), any());
    }
}
