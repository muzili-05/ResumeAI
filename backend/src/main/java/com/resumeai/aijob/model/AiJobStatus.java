package com.resumeai.aijob.model;

/**
 * AI 后台任务的生命周期状态。
 */
public enum AiJobStatus {
    PENDING,
    RUNNING,
    WAITING_HUMAN,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
