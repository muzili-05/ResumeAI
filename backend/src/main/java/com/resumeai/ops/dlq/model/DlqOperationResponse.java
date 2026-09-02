package com.resumeai.ops.dlq.model;

/** DLQ 批处理结果。 */
public record DlqOperationResponse(
        String operationId,
        String queue,
        String action,
        int processed,
        String status
) {
}
