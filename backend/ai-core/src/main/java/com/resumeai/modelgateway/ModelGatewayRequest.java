package com.resumeai.modelgateway;

/**
 * 一次模型调用的输入快照。
 *
 * @param useCase 业务场景，例如 resume_parse、resume_optimize、interview_question
 * @param systemPrompt 系统提示词
 * @param userPrompt 用户提示词
 * @param maxOutputTokens 最大输出 Token 预算
 * @param temperature 温度参数
 */
public record ModelGatewayRequest(
        String useCase,
        String systemPrompt,
        String userPrompt,
        int maxOutputTokens,
        double temperature
) {
    public ModelGatewayRequest {
        if (useCase == null || useCase.isBlank()) {
            throw new IllegalArgumentException("useCase must not be blank");
        }
        if (systemPrompt == null || systemPrompt.isBlank()) {
            throw new IllegalArgumentException("systemPrompt must not be blank");
        }
        if (userPrompt == null || userPrompt.isBlank()) {
            throw new IllegalArgumentException("userPrompt must not be blank");
        }
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
        if (temperature < 0 || temperature > 2) {
            throw new IllegalArgumentException("temperature must be between 0 and 2");
        }
    }
}
