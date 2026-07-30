package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 一个 Run 创建时冻结的 A3 计划元数据与执行预算。 */
@Getter
@Setter
@TableName("agent_run_policies")
public class AgentRunPolicyEntity {
    @TableId
    private Long runId;
    private Long planArtifactId;
    private String planHash;
    private String plannerVersion;
    private String policyVersion;
    private String toolRegistryHash;
    private String planStatus;
    private String rejectionCode;
    private Integer maxSteps;
    private Integer maxToolCalls;
    private Integer usedToolCalls;
    private Integer maxModelCalls;
    private Integer usedModelCalls;
    private Long runTimeoutMs;
    private Long stepTimeoutMs;
    private Integer stepMaxAttempts;
    private LocalDateTime deadlineAt;
    private Long traceRevision;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
