package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.aiclient.CareerAiGateway;
import com.resumeai.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RagControllerTest {
    private CareerAiGateway service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(CareerAiGateway.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new RagController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void wrapsSearchResultsInApiResponse() throws Exception {
        when(service.search("Redis", 3, "alice"))
                .thenReturn(java.util.List.of(new RagSearchResult("1", 0.9, "缓存", "redis.md")));

        mockMvc.perform(get("/api/rag/search").principal(new TestingAuthenticationToken("alice", null)).param("query", "Redis").param("topK", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].source").value("redis.md"));

        verify(service).search("Redis", 3, "alice");
    }
}
