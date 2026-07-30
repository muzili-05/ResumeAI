package com.resumeai.agent.model;

/**
 * 一次工具调用的不可逆状态。
 *
 * <p>失败后的重试会创建新的 {@code attemptNo/callNo} 记录，不会重置终态记录。</p>
 */
public enum ToolCallStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    SUPERSEDED,
    CANCELLED,
    REJECTED
}
