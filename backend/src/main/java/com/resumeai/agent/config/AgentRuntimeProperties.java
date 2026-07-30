package com.resumeai.agent.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Career Agent 受控工作流、预算与中断恢复配置。
 *
 * <p>这些值只用于创建新 Run，并会冻结到持久化策略中。执行历史 Run 时必须读取它
 * 自己的 workflowVersion 与策略快照，不能让运行时配置改写已经接受的计划。</p>
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "career.agent")
public class AgentRuntimeProperties {
    public static final String EVIDENCE_WORKFLOW_VERSION = "career-evidence-v2";
    public static final String CONTROLLED_WORKFLOW_VERSION = "career-controlled-v3";
    public static final String FACT_HUMAN_WORKFLOW_VERSION =
            "career-fact-human-v4";

    /**
     * 是否允许后台线程执行 Agent Run。
     *
     * <p>关闭时仍可创建 Run 和步骤，便于维护窗口以及确定性的检查点恢复验收。</p>
     */
    private boolean enabled = true;

    /** 新建 Run 使用的工作流协议版本。 */
    @NotBlank
    @Pattern(regexp = "(?:career-evidence-v2|career-controlled-v3|career-fact-human-v4)")
    private String workflowVersion = FACT_HUMAN_WORKFLOW_VERSION;

    /** 受控 Planner 协议版本。 */
    @NotBlank
    @Pattern(regexp = "controlled-planner-v1")
    private String plannerVersion = "controlled-planner-v1";

    /** 冻结预算规则的版本，便于回放时解释历史策略。 */
    @NotBlank
    @Pattern(regexp = "controlled-policy-v1")
    private String policyVersion = "controlled-policy-v1";

    /** RUNNING 步骤超过该时间未提交检查点时，允许回收其执行令牌。 */
    @Min(1_000)
    @Max(86_400_000)
    private long staleAfterMs = 600_000;

    /** 单次 Run 允许物化的最大步骤数；低于合法计划时由 PLAN 安全拒绝。 */
    @Min(2)
    @Max(64)
    private int maxSteps = 8;

    /** 单次 Run 可预占的工具调用总数，失败和超时不退款。 */
    @Min(0)
    @Max(128)
    private int maxToolCalls = 8;

    /** 单次 Run 可预占的模型调用总数。 */
    @Min(0)
    @Max(32)
    private int maxModelCalls = 2;

    /** Run 从创建开始允许执行的最长时间。 */
    @Min(1_000)
    @Max(86_400_000)
    private long runTimeoutMs = 600_000;

    /** 未被具体工具策略缩短时的单工具调用上限。 */
    @Min(1_000)
    @Max(300_000)
    private long stepTimeoutMs = 45_000;

    /** 单步骤最大尝试次数的服务端上限。 */
    @Min(1)
    @Max(8)
    private int stepMaxAttempts = 2;

    @Min(1)
    @Max(60_000)
    private long retryInitialBackoffMs = 250;

    @Min(1)
    @Max(60_000)
    private long retryMaxBackoffMs = 2_000;

    @Min(1)
    @Max(64)
    private int toolCorePoolSize = 2;

    @Min(1)
    @Max(64)
    private int toolMaxPoolSize = 4;

    @Min(0)
    @Max(10_000)
    private int toolQueueCapacity = 16;

    public static boolean isControlledWorkflowVersion(String version) {
        return CONTROLLED_WORKFLOW_VERSION.equals(version)
                || FACT_HUMAN_WORKFLOW_VERSION.equals(version);
    }
}
