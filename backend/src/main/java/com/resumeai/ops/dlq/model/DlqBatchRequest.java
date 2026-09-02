package com.resumeai.ops.dlq.model;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** DLQ 重放/丢弃请求。 */
public record DlqBatchRequest(
        @Min(1) @Max(100) Integer limit,
        @Size(max = 200) String reason
) {
}
