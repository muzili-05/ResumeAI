package com.resumeai.aiinternal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aiclient.AiRuntimeProperties;
import com.resumeai.aicontract.AiContract;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.logging.RequestIdContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 对内部接口执行共享令牌、请求标识和截止时间校验。 */
public class InternalRequestFilter extends OncePerRequestFilter {
    private final AiRuntimeProperties properties;
    private final ObjectMapper objectMapper;

    InternalRequestFilter(AiRuntimeProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(AiContract.INTERNAL_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!tokenMatches(request.getHeader(AiContract.TOKEN_HEADER))) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHORIZED, "内部服务凭据无效");
            return;
        }
        String requestId = request.getHeader(AiContract.REQUEST_ID_HEADER);
        if (!RequestIdContext.isSafe(requestId)) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "请求标识无效");
            return;
        }
        try {
            long deadline = Long.parseLong(request.getHeader(AiContract.DEADLINE_HEADER));
            if (deadline <= System.currentTimeMillis()) {
                writeError(response, HttpServletResponse.SC_REQUEST_TIMEOUT, ErrorCode.UPSTREAM_SERVICE_ERROR, "请求已超过截止时间");
                return;
            }
        } catch (RuntimeException exception) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "请求截止时间无效");
            return;
        }
        response.setHeader(AiContract.REQUEST_ID_HEADER, requestId);
        // 与业务服务使用同一请求标识，AI 侧日志可按 requestId 检索。
        MDC.put(RequestIdContext.MDC_KEY, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(RequestIdContext.MDC_KEY);
        }
    }

    private boolean tokenMatches(String supplied) {
        if (supplied == null || properties.getInternalToken() == null) return false;
        return MessageDigest.isEqual(
                supplied.getBytes(StandardCharsets.UTF_8),
                properties.getInternalToken().getBytes(StandardCharsets.UTF_8));
    }

    private void writeError(HttpServletResponse response, int status, ErrorCode code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(code, message));
    }
}
