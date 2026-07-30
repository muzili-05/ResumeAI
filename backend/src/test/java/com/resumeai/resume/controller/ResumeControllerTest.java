package com.resumeai.resume.controller;

import com.resumeai.common.exception.GlobalExceptionHandler;
import com.resumeai.resume.service.ResumeAnalysisService;
import com.resumeai.resume.service.ResumeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ResumeControllerTest {

    @Mock
    private ResumeService resumeService;

    @Mock
    private ResumeAnalysisService analysisService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ResumeController controller = new ResumeController(resumeService, analysisService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldRejectPageSizeAboveFiftyBeforeCallingService() throws Exception {
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                "alice",
                null,
                List.of()
        );

        mockMvc.perform(get("/api/resumes")
                        .param("size", "51")
                        .principal(authentication))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("每页数量不能超过 50"));

        verifyNoInteractions(resumeService);
    }

    @Test
    void shouldDeleteResumeForAuthenticatedOwner() throws Exception {
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                "alice",
                null,
                List.of()
        );

        mockMvc.perform(delete("/api/resumes/42").principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(resumeService).delete(42L, "alice");
    }
}
