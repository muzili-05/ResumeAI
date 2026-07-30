package com.resumeai.agent.service;

import com.resumeai.agent.model.ToolCallStatus;

/**
 * 工具已经取得持久化调用租约、但未能产生可提交结果。
 *
 * <p>只携带安全错误码和调用 ID，不把模型响应、简历或 JD 放入异常消息与日志。</p>
 */
public class AgentToolExecutionException extends RuntimeException {
    private final Long toolCallId;
    private final ToolCallStatus callStatus;
    private final String safeErrorCode;
    private final boolean retryable;
    private final long latencyMs;

    public AgentToolExecutionException(
            Long toolCallId,
            ToolCallStatus callStatus,
            String safeErrorCode,
            boolean retryable,
            long latencyMs,
            Throwable cause
    ) {
        super("Agent 工具执行失败，code=" + safeErrorCode, cause);
        this.toolCallId = toolCallId;
        this.callStatus = callStatus;
        this.safeErrorCode = safeErrorCode;
        this.retryable = retryable;
        this.latencyMs = latencyMs;
    }

    public Long toolCallId() {
        return toolCallId;
    }

    public ToolCallStatus callStatus() {
        return callStatus;
    }

    public String safeErrorCode() {
        return safeErrorCode;
    }

    public boolean retryable() {
        return retryable;
    }

    public long latencyMs() {
        return latencyMs;
    }
}
