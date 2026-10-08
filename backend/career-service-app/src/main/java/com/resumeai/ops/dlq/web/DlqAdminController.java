package com.resumeai.ops.dlq.web;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.ops.dlq.model.DlqBatchRequest;
import com.resumeai.ops.dlq.model.DlqMessageSummary;
import com.resumeai.ops.dlq.model.DlqOperationResponse;
import com.resumeai.ops.dlq.model.DlqQueueSummary;
import com.resumeai.ops.dlq.service.DlqAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 受令牌保护的 DLQ 概览、摘要查看、重放和丢弃接口。 */
@RestController
@RequestMapping("/api/ops/dlq")
@RequiredArgsConstructor
@Validated
public class DlqAdminController {
    private static final String ADMIN_TOKEN_HEADER = "X-DLQ-Admin-Token";

    private final DlqAdminService service;
    private final DlqAdminAuthorization authorization;

    @GetMapping
    public ApiResponse<List<DlqQueueSummary>> queues(
            Authentication authentication,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String token
    ) {
        authorization.require(authentication, token);
        return ApiResponse.ok(service.queues());
    }

    @GetMapping("/{queue}/messages")
    public ApiResponse<List<DlqMessageSummary>> peek(
            @PathVariable String queue,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            Authentication authentication,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String token
    ) {
        authorization.require(authentication, token);
        return ApiResponse.ok(service.peek(queue, limit));
    }

    @PostMapping("/{queue}/replay")
    public ApiResponse<DlqOperationResponse> replay(
            @PathVariable String queue,
            @Valid @RequestBody DlqBatchRequest request,
            Authentication authentication,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String token
    ) {
        authorization.require(authentication, token);
        return ApiResponse.ok(service.replay(
                queue,
                request.limit() == null ? 1 : request.limit(),
                authentication.getName(),
                request.reason()
        ));
    }

    @PostMapping("/{queue}/discard")
    public ApiResponse<DlqOperationResponse> discard(
            @PathVariable String queue,
            @Valid @RequestBody DlqBatchRequest request,
            Authentication authentication,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String token
    ) {
        authorization.require(authentication, token);
        return ApiResponse.ok(service.discard(
                queue,
                request.limit() == null ? 1 : request.limit(),
                authentication.getName(),
                request.reason()
        ));
    }
}
