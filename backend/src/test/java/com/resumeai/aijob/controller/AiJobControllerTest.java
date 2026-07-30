package com.resumeai.aijob.controller;

import com.resumeai.aijob.dto.AiJobResponse;
import com.resumeai.aijob.service.AiJobService;
import com.resumeai.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiJobControllerTest {
    private AiJobService service;
    private MockMvc mockMvc;
    private Authentication authentication;

    @BeforeEach
    void setUp() {
        service = mock(AiJobService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AiJobController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authentication = UsernamePasswordAuthenticationToken.authenticated(
                "alice",
                null,
                List.of()
        );
    }

    @Test
    void shouldCreateOwnedResumeOptimizationJob() throws Exception {
        when(service.createResumeOptimization(7L, "Java 后端", "alice"))
                .thenReturn(job());

        mockMvc.perform(post("/api/ai-jobs/resume-optimization/7")
                        .principal(authentication)
                        .contentType("application/json")
                        .content("{\"jobDescription\":\"Java 后端\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(88))
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        verify(service).createResumeOptimization(7L, "Java 后端", "alice");
    }

    @Test
    void shouldQueryTaskUsingAuthenticatedOwner() throws Exception {
        when(service.detail(88L, "alice")).thenReturn(job());

        mockMvc.perform(get("/api/ai-jobs/88").principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(88));

        verify(service).detail(88L, "alice");
    }

    private AiJobResponse job() {
        LocalDateTime now = LocalDateTime.of(2026, 7, 28, 10, 0);
        return new AiJobResponse(
                88L,
                "RESUME_OPTIMIZATION",
                7L,
                "PENDING",
                null,
                null,
                null,
                null,
                0,
                null,
                now,
                now
        );
    }
}
