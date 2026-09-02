package com.resumeai.ops.dlq.model;

/** 已允许运维操作的死信队列及其重放目的地。 */
public record DlqTarget(String queue, String exchange, String routingKey) {
}
