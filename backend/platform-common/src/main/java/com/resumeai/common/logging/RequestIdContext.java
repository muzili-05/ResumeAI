package com.resumeai.common.logging;

import org.slf4j.MDC;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求标识在日志上下文（MDC）中的统一约定，贯穿 API、Worker 与 AI 服务。
 *
 * <p>只接受字母、数字和 {@code ._-}，最长 64 位，避免外部传入的标识污染日志。</p>
 */
public final class RequestIdContext {
    public static final String MDC_KEY = "requestId";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private RequestIdContext() {
    }

    public static boolean isSafe(String requestId) {
        return requestId != null && SAFE_REQUEST_ID.matcher(requestId).matches();
    }

    /** 当前线程日志上下文中的请求标识；不存在或格式不安全时为空。 */
    public static Optional<String> current() {
        String requestId = MDC.get(MDC_KEY);
        return isSafe(requestId) ? Optional.of(requestId) : Optional.empty();
    }

    /** 沿用当前请求标识；没有时生成新的 UUID。 */
    public static String currentOrNew() {
        return current().orElseGet(() -> UUID.randomUUID().toString());
    }

    /** 包装异步任务：在执行线程中恢复提交线程的日志上下文，结束后还原。 */
    public static Runnable propagate(Runnable task) {
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (captured == null) MDC.clear(); else MDC.setContextMap(captured);
            try {
                task.run();
            } finally {
                if (previous == null) MDC.clear(); else MDC.setContextMap(previous);
            }
        };
    }
}
