package com.resumeai.common.exception;

import com.resumeai.common.api.ErrorCode;
import lombok.Getter;

/**
 * BusinessException 表示项目运行过程中可识别的异常。
 */
@Getter
public class BusinessException extends RuntimeException {

    /** 供统一异常处理器映射 HTTP 状态和响应码的业务错误码。 */
    private final ErrorCode errorCode;

    /** @param message 自定义业务错误信息 */
    public BusinessException(String message) {
        this(ErrorCode.BUSINESS_ERROR, message);
    }

    /** @param errorCode 业务错误码 */
    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    /**
     * @param errorCode 业务错误码
     * @param message 自定义错误信息
     */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
