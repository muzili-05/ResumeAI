package com.resumeai.ops.dlq.model;

/** 死信队列的只读概览，不返回消息正文。 */
public record DlqQueueSummary(
        String queue,
        String replayExchange,
        String replayRoutingKey,
        long messageCount,
        long consumerCount
) {
}
