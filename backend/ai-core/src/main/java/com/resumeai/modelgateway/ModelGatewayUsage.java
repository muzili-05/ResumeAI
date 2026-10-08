package com.resumeai.modelgateway;

/**
 * 模型调用计量快照。
 *
 * <p>字符级规模永远保留，用于没有外部 usage 的本地降级与安全审计。
 * Provider 返回真实 token usage 时，provider*Tokens 和 estimatedCostMicros 才有值。
 * 因此调用方必须通过 usageSource 区分 CHAR_ESTIMATE 与 PROVIDER_USAGE。</p>
 *
 * @param promptChars 系统 Prompt 与用户 Prompt 的字符数
 * @param completionChars 模型返回正文字符数
 * @param totalChars 总字符数
 * @param providerPromptTokens Provider 返回的输入 token 数；没有真实 usage 时为 null
 * @param providerCompletionTokens Provider 返回的输出 token 数；没有真实 usage 时为 null
 * @param providerTotalTokens Provider 返回的总 token 数；没有真实 usage 时为 null
 * @param estimatedCostMicros 按配置估算的成本微单位；没有真实 token 时为 null
 * @param costCurrency 成本币种；当前只作为配置标签记录
 * @param usageSource 计量来源：CHAR_ESTIMATE 或 PROVIDER_USAGE
 */
public record ModelGatewayUsage(
        int promptChars,
        int completionChars,
        int totalChars,
        Integer providerPromptTokens,
        Integer providerCompletionTokens,
        Integer providerTotalTokens,
        Long estimatedCostMicros,
        String costCurrency,
        String usageSource
) {
    public ModelGatewayUsage(int promptChars, int completionChars, int totalChars) {
        this(promptChars, completionChars, totalChars, null, null, null, null, null, "CHAR_ESTIMATE");
    }

    public ModelGatewayUsage {
        if (promptChars < 0 || completionChars < 0 || totalChars < 0) {
            throw new IllegalArgumentException("usage counters must not be negative");
        }
        if (promptChars + completionChars != totalChars) {
            throw new IllegalArgumentException("totalChars must equal promptChars + completionChars");
        }
        if (usageSource == null || usageSource.isBlank()) {
            throw new IllegalArgumentException("usageSource must not be blank");
        }
        boolean hasProviderUsage = providerPromptTokens != null
                || providerCompletionTokens != null
                || providerTotalTokens != null;
        if (hasProviderUsage) {
            if (providerPromptTokens == null || providerCompletionTokens == null || providerTotalTokens == null) {
                throw new IllegalArgumentException("provider token usage must be complete");
            }
            if (providerPromptTokens < 0 || providerCompletionTokens < 0 || providerTotalTokens < 0) {
                throw new IllegalArgumentException("provider token usage must not be negative");
            }
            if (providerTotalTokens < providerPromptTokens + providerCompletionTokens) {
                throw new IllegalArgumentException("providerTotalTokens must cover prompt and completion tokens");
            }
            if (!"PROVIDER_USAGE".equals(usageSource)) {
                throw new IllegalArgumentException("provider token usage must use PROVIDER_USAGE source");
            }
        } else if (!"CHAR_ESTIMATE".equals(usageSource)) {
            throw new IllegalArgumentException("missing provider usage must use CHAR_ESTIMATE source");
        }
        if (estimatedCostMicros != null && estimatedCostMicros < 0) {
            throw new IllegalArgumentException("estimatedCostMicros must not be negative");
        }
    }
}
