package com.resumeai.common.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/** Records one concise, searchable log entry for every API request. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class RequestLoggingFilter extends OncePerRequestFilter {
    /** 在请求和响应之间传递链路标识的 HTTP 头名称。 */
    public static final String REQUEST_ID_HEADER = "X-Request-ID";
    private static final String REQUEST_ID_MDC_KEY = "requestId";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final long SLOW_REQUEST_THRESHOLD_MS = 1_000;

    /**
     * 执行 shouldNotFilter 对应的业务操作。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    /**
     * 执行 doFilterInternal 对应的业务操作。
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param response 方法调用所需的 response 参数
     *
     * @param filterChain 方法调用所需的 filterChain 参数
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String requestId = requestId(request);
        long startedAt = System.nanoTime();
        MDC.put(REQUEST_ID_MDC_KEY, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
            if (durationMs >= SLOW_REQUEST_THRESHOLD_MS) {
                log.warn(
                        "event=slow_http_request method={} path={} status={} durationMs={} requestId={}",
                        request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs, requestId
                );
            } else {
                log.info(
                        "event=http_request_completed method={} path={} status={} durationMs={} requestId={}",
                        request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs, requestId
                );
            }
            MDC.remove(REQUEST_ID_MDC_KEY);
        }
    }

    private String requestId(HttpServletRequest request) {
        String supplied = request.getHeader(REQUEST_ID_HEADER);
        return supplied != null && SAFE_REQUEST_ID.matcher(supplied).matches()
                ? supplied
                : UUID.randomUUID().toString();
    }
}
