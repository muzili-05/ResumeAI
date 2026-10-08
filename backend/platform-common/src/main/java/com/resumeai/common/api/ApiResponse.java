package com.resumeai.common.api;

/**
 * ApiResponse 封装接口返回给调用方的数据。
 */
public record ApiResponse<T>(boolean success, T data, String code, String message) {

    /**
     * 执行 ok 对应的业务操作。
     *
     * @param <T> 响应数据类型
     * @param data 方法调用所需的 data 参数
     * @return 方法执行结果
     */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, "SUCCESS", "操作成功");
    }

    /**
     * 执行 fail 对应的业务操作。
     *
     * @param <T> 响应数据类型
     * @param message 方法调用所需的 message 参数
     * @return 方法执行结果
     */
    public static <T> ApiResponse<T> fail(String message) {
        return fail(ErrorCode.BUSINESS_ERROR, message);
    }

    /**
     * 执行 fail 对应的业务操作。
     *
     * @param <T> 响应数据类型
     * @param errorCode 方法调用所需的 errorCode 参数
     * @return 方法执行结果
     */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.getDefaultMessage());
    }

    /**
     * 执行 fail 对应的业务操作。
     *
     * @param <T> 响应数据类型
     * @param errorCode 方法调用所需的 errorCode 参数
     *
     * @param message 方法调用所需的 message 参数
     * @return 方法执行结果
     */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message) {
        return new ApiResponse<>(false, null, errorCode.name(), message);
    }
}
