package com.resumeai.modelgateway;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 模型网关配置。
 *
 * <p>这些配置会在启动时绑定并校验，用于冻结“当前环境到底选择哪个 Provider、哪个模型、
 * 单次 Prompt 最大长度”等信息，避免模型调用散落在业务代码里。</p>
 */
@Validated
@ConfigurationProperties(prefix = "ai.model-gateway")
public class ModelGatewayProperties {
    /**
     * 是否允许真实调用模型网关。关闭后统一返回空结果，业务走本地降级。
     */
    private boolean enabled = true;

    /**
     * Provider 名称。当前可用值：deepseek、local-demo、agy（仅本地）。
     */
    @NotBlank
    private String provider = "deepseek";

    /**
     * 记录和展示用的模型名称；DeepSeek 实际 HTTP 请求仍读取 deepseek.model。
     */
    @NotBlank
    private String modelName = "deepseek-v4-flash";

    /**
     * 单次用户 Prompt 最大字符数，防止前端误传超大文本导致不可控费用或超时。
     * 简历分析只把约一半预算给简历，8000 时简历只剩 3934 字，长简历后半段的证据会被截掉。
     */
    @Min(500)
    @Max(20_000)
    private int maxPromptChars = 16_000;

    /**
     * 输入 token 每 1000 个的成本微单位。默认 0 表示只记录 token，不估算费用。
     */
    @Min(0)
    @Max(10_000_000)
    private long inputTokenPriceMicrosPer1k = 0;

    /**
     * 输出 token 每 1000 个的成本微单位。默认 0 表示只记录 token，不估算费用。
     */
    @Min(0)
    @Max(10_000_000)
    private long outputTokenPriceMicrosPer1k = 0;

    /**
     * 成本币种标签，只用于报告展示，不做汇率换算。
     */
    @NotBlank
    private String costCurrency = "USD";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public int getMaxPromptChars() {
        return maxPromptChars;
    }

    public void setMaxPromptChars(int maxPromptChars) {
        this.maxPromptChars = maxPromptChars;
    }

    public long getInputTokenPriceMicrosPer1k() {
        return inputTokenPriceMicrosPer1k;
    }

    public void setInputTokenPriceMicrosPer1k(long inputTokenPriceMicrosPer1k) {
        this.inputTokenPriceMicrosPer1k = inputTokenPriceMicrosPer1k;
    }

    public long getOutputTokenPriceMicrosPer1k() {
        return outputTokenPriceMicrosPer1k;
    }

    public void setOutputTokenPriceMicrosPer1k(long outputTokenPriceMicrosPer1k) {
        this.outputTokenPriceMicrosPer1k = outputTokenPriceMicrosPer1k;
    }

    public String getCostCurrency() {
        return costCurrency;
    }

    public void setCostCurrency(String costCurrency) {
        this.costCurrency = costCurrency;
    }
}
