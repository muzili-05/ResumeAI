package com.resumeai.modelgateway;

/**
 * 模型调用计量快照。
 *
 * <p>A6.3 当前只记录字符级输入/输出规模，不能等同于真实 Token 或真实费用。
 * 后续 Provider 返回 usage 后，应在此基础上补充真实 Token 和成本字段。</p>
 *
 * @param promptChars 系统 Prompt 与用户 Prompt 的字符数
 * @param completionChars 模型返回正文字符数
 * @param totalChars 总字符数
 */
public record ModelGatewayUsage(
        int promptChars,
        int completionChars,
        int totalChars
) {
    public ModelGatewayUsage {
        if (promptChars < 0 || completionChars < 0 || totalChars < 0) {
            throw new IllegalArgumentException("usage counters must not be negative");
        }
        if (promptChars + completionChars != totalChars) {
            throw new IllegalArgumentException("totalChars must equal promptChars + completionChars");
        }
    }
}
