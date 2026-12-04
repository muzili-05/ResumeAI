package com.resumeai.common.api;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * ErrorCode 封装对应模块的数据或业务职责。
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    /** 通用业务处理失败。 */
    BUSINESS_ERROR(HttpStatus.BAD_REQUEST, "业务处理失败"),
    /** 请求参数校验失败。 */
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "请求参数不正确"),
    /** 上传文件超过允许大小。 */
    FILE_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "上传文件过大"),
    /** 用户名或密码不正确。 */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "用户名或密码错误"),
    /** 请求没有有效身份凭据。 */
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "未认证或访问令牌无效"),
    /** 已认证用户没有访问权限。 */
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "无权访问该资源"),
    /** 请求的业务资源不存在。 */
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "请求的资源不存在"),
    /** 注册用户名已经存在。 */
    USERNAME_ALREADY_EXISTS(HttpStatus.CONFLICT, "用户名已存在"),
    /** 资源当前状态与请求操作冲突。 */
    RESOURCE_STATE_CONFLICT(HttpStatus.CONFLICT, "资源当前状态不允许该操作"),
    /** 同一业务请求被重复提交。 */
    DUPLICATE_SUBMISSION(HttpStatus.CONFLICT, "请勿重复提交"),
    /** 请求频率超过当前接口允许的上限。 */
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后重试"),
    /** 限流存储暂时不可用，无法安全处理高成本请求。 */
    RATE_LIMIT_BACKEND_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "服务暂时繁忙，请稍后重试"),
    /** 登录态存储（Redis）暂时不可用，无法判断是否已登录。 */
    LOGIN_SESSION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "登录状态服务暂时不可用，请稍后重试"),
    /** 外部服务或内部能力调用失败。 */
    UPSTREAM_SERVICE_ERROR(HttpStatus.BAD_GATEWAY, "上游服务暂时不可用"),
    /** 业务服务对 AI 服务的并发调用已达上限，快速失败以保护业务线程。 */
    AI_SERVICE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "AI 服务繁忙，请稍后重试"),
    /** 未预期的服务器内部错误。 */
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误");

    private final HttpStatus status;
    private final String defaultMessage;
}
