package com.resumeai.modelgateway;

/**
 * 模型网关输出结果。
 *
 * @param provider 实际使用的 Provider
 * @param modelName 实际记录的模型名称
 * @param content 模型返回正文
 * @param latencyMs 调用耗时毫秒数
 * @param usage 字符级计量快照，不等同于真实 Token 或费用
 */
public record ModelGatewayResult(
        String provider,
        String modelName,
        String content,
        long latencyMs,
        ModelGatewayUsage usage
) {
}
