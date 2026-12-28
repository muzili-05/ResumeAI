package com.resumeai.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 在进入 Controller 前限制公网认证尝试和高成本 AI 请求。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ApiRateLimitFilter extends OncePerRequestFilter {
    private static final String AUTH_SCOPE = "auth";
    private static final String AI_SCOPE = "ai";

    private final RateLimitProperties properties;
    private final RedisRequestRateLimiter rateLimiter;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.enabled() || limitRule(request) == null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        LimitRule rule = limitRule(request);
        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String subject = subject(request, rule.scope());
        if (subject == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            if (rateLimiter.tryAcquire(
                    rule.scope(),
                    subject,
                    rule.maximum(),
                    properties.windowSeconds()
            )) {
                filterChain.doFilter(request, response);
                return;
            }
        } catch (RuntimeException exception) {
            log.warn("限流组件（Redis）异常：event=rate_limit_backend_failed scope={} failOpen={}", rule.scope(), properties.failOpen());
            if (properties.failOpen()) {
                filterChain.doFilter(request, response);
                return;
            }
            writeError(response, ErrorCode.RATE_LIMIT_BACKEND_UNAVAILABLE);
            return;
        }

        response.setHeader("Retry-After", Integer.toString(properties.windowSeconds()));
        writeError(response, ErrorCode.RATE_LIMITED);
    }

    private LimitRule limitRule(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        String path = request.getRequestURI();
        if ("/api/auth/login".equals(path) || "/api/auth/register".equals(path)) {
            return new LimitRule(AUTH_SCOPE, properties.authMaxRequests());
        }
        if (isAiMutation(path)) {
            return new LimitRule(AI_SCOPE, properties.aiMaxRequests());
        }
        return null;
    }

    private boolean isAiMutation(String path) {
        return path.startsWith("/api/analysis/")
                || path.startsWith("/api/interviews/sessions")
                || path.startsWith("/api/ai-jobs/")
                || "/api/knowledge".equals(path)
                || (path.startsWith("/api/resumes/")
                && (path.endsWith("/analysis") || path.endsWith("/optimize")));
    }

    private String subject(HttpServletRequest request, String scope) {
        if (AUTH_SCOPE.equals(scope)) {
            return "ip:" + request.getRemoteAddr();
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        return "user:" + authentication.getName();
    }

    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.fail(errorCode));
    }

    private record LimitRule(String scope, int maximum) {
    }
}
