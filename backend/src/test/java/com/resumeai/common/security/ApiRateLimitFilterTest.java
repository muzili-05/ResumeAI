package com.resumeai.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApiRateLimitFilterTest {
    private final RedisRequestRateLimiter rateLimiter = mock(RedisRequestRateLimiter.class);
    private final RateLimitProperties properties = new RateLimitProperties(true, 60, 10, 30, false);
    private final ApiRateLimitFilter filter = new ApiRateLimitFilter(
            properties,
            rateLimiter,
            new ObjectMapper()
    );

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldReturn429WhenAuthenticationIpExceedsLimit() throws Exception {
        MockHttpServletRequest request = post("/api/auth/login");
        request.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(rateLimiter.tryAcquire("auth", "ip:203.0.113.10", 10, 60)).thenReturn(false);

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        assertThat(response.getContentAsString()).contains("RATE_LIMITED");
    }

    @Test
    void shouldUseAuthenticatedUsernameForAiLimit() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("alice", null, java.util.List.of())
        );
        MockHttpServletRequest request = post("/api/interviews/sessions/42/answers");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(rateLimiter.tryAcquire("ai", "user:alice", 30, 60)).thenReturn(true);

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(200);
        verify(rateLimiter).tryAcquire("ai", "user:alice", 30, 60);
    }

    @Test
    void shouldIgnoreReadOnlyRequests() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/interviews/sessions/42");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(rateLimiter);
    }

    @Test
    void shouldFailClosedWhenRedisIsUnavailable() throws Exception {
        MockHttpServletRequest request = post("/api/auth/register");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(rateLimiter.tryAcquire("auth", "ip:127.0.0.1", 10, 60))
                .thenThrow(new IllegalStateException("redis unavailable"));

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("RATE_LIMIT_BACKEND_UNAVAILABLE");
    }

    private MockHttpServletRequest post(String path) {
        return new MockHttpServletRequest("POST", path);
    }
}
