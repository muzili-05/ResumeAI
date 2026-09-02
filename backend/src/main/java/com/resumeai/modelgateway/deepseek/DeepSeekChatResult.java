package com.resumeai.modelgateway.deepseek;

/**
 * DeepSeek 对话补全结果。
 *
 * <p>content 是模型返回正文；usage 只在 Provider 响应中包含 token 统计时存在。
 * 不存在 usage 时，上层只能记录字符级规模，不能把字符数包装成真实 token。</p>
 */
public record DeepSeekChatResult(
        String content,
        ProviderUsage usage
) {
    public record ProviderUsage(
            int promptTokens,
            int completionTokens,
            int totalTokens
    ) {
        public ProviderUsage {
            if (promptTokens < 0 || completionTokens < 0 || totalTokens < 0) {
                throw new IllegalArgumentException("provider token usage must not be negative");
            }
            if (totalTokens < promptTokens + completionTokens) {
                throw new IllegalArgumentException("totalTokens must cover promptTokens + completionTokens");
            }
        }
    }
}
