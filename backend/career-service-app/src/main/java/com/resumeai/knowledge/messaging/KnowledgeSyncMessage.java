package com.resumeai.knowledge.messaging;

/**
 * 知识库同步消息，只带编号；入库还是删除由消费者按数据库当前状态决定。
 *
 * @param documentId 文档编号
 * @param requestId 发起请求的标识，用于串联日志
 */
public record KnowledgeSyncMessage(Long documentId, String requestId) {
}
