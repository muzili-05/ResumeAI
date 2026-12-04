package com.resumeai.common.exception;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * GlobalExceptionHandler 封装对应模块的数据或业务职责。
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /**
     * 处理对应的请求或异常。
     *
     * @param exception 方法调用所需的 exception 参数
     * @return 方法执行结果
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException exception) {
        ErrorCode errorCode = exception.getErrorCode();
        return ResponseEntity
                .status(errorCode.getStatus())
                .body(ApiResponse.fail(errorCode, exception.getMessage()));
    }

    /**
     * 处理对应的请求或异常。
     *
     * @param exception 方法调用所需的 exception 参数
     * @return 方法执行结果
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBindException(BindException exception) {
        String message = exception.getFieldErrors().isEmpty()
                ? ErrorCode.VALIDATION_FAILED.getDefaultMessage()
                : exception.getFieldErrors().get(0).getDefaultMessage();
        return response(ErrorCode.VALIDATION_FAILED, message);
    }

    /**
     * 统一处理类型转换、请求体读取和方法级校验失败。
     *
     * @param exception Spring MVC 抛出的无效请求异常
     * @return 参数校验失败响应
     */
    @ExceptionHandler({
            MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class,
            MissingServletRequestPartException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleInvalidRequest(Exception exception) {
        return response(
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.getDefaultMessage()
        );
    }

    /**
     * 请求体读取失败时返回 400；反序列化器主动抛出的业务异常（如密码解密失败）保留它自己的提示。
     *
     * @param exception Jackson 读取请求体失败的包装异常
     * @return 参数校验失败响应
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadableBody(HttpMessageNotReadableException exception) {
        if (exception.getMostSpecificCause() instanceof BusinessException businessException) {
            return handleBusinessException(businessException);
        }
        return response(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.getDefaultMessage());
    }

    /**
     * 处理对应的请求或异常。
     * @return 方法执行结果
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleUploadSizeException() {
        return response(ErrorCode.FILE_TOO_LARGE, "上传文件不能超过 10MB");
    }

    /**
     * 处理对应的请求或异常。
     * @return 方法执行结果
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResourceFoundException() {
        return response(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND.getDefaultMessage());
    }

    /**
     * 处理对应的请求或异常。
     *
     * @param exception 方法调用所需的 exception 参数
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(
            Exception exception,
            HttpServletRequest request
    ) {
        log.error("未处理的异常：{} {}", request.getMethod(), request.getRequestURI(), exception);
        return response(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.getDefaultMessage());
    }

    private ResponseEntity<ApiResponse<Void>> response(ErrorCode errorCode, String message) {
        return ResponseEntity
                .status(errorCode.getStatus())
                .body(ApiResponse.fail(errorCode, message));
    }
}
