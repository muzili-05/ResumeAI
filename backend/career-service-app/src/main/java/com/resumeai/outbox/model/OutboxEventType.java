package com.resumeai.outbox.model;

/**
 * 可靠事件类型白名单，避免发布器接收无法识别的任意消息。
 */
public enum OutboxEventType {
    RESUME_PARSE_REQUESTED,
    KNOWLEDGE_SYNC_REQUESTED
}
