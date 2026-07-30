package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** Planner 验证通过后为一个物化 Step 冻结的工具、超时和失败策略。 */
@Getter
@Setter
@TableName("agent_step_policies")
public class AgentStepPolicyEntity {
    @TableId
    private Long stepId;
    private Long runId;
    private String nodeId;
    private String artifactType;
    private String toolName;
    private String toolVersion;
    private String inputSchema;
    private String outputSchema;
    private String schemaVersion;
    private String executionKind;
    private Long timeoutMs;
    private Integer maxAttempts;
    private Integer modelCallCost;
    private String failurePolicy;
    private LocalDateTime nextRetryTime;
    private LocalDateTime leaseExpiresTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
