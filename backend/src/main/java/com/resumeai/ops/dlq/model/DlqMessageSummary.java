package com.resumeai.ops.dlq.model;

/** 死信消息摘要，正文只返回摘要哈希，防止简历内容泄露到运维接口。 */
public record DlqMessageSummary(
        String queue,
        String messageId,
        String contentType,
        long payloadBytes,
        boolean redelivered,
        String payloadSha256
) {
}
