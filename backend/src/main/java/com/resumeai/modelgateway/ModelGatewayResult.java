package com.resumeai.modelgateway;

/**
 * 模型网关输出结果。
 *
 * @param provider 实际使用的 Provider
 * @param modelName 实际记录的模型名称
 * @param content 模型返回正文
 * @param latencyMs 调用耗时毫秒数
 */
public record ModelGatewayResult(
        String provider,
        String modelName,
        String content,
        long latencyMs
) {
}
