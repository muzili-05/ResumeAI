package com.resumeai.agent.model;

/** 人工确认记录状态；Run 等待状态与记录状态分开持久化。 */
public enum HumanConfirmationStatus {
    PENDING,
    ANSWERED,
    CANCELLED
}
