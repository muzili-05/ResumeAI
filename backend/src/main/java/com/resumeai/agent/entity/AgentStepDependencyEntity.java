package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 一个已验证计划节点对前置节点的不可变依赖边。 */
@Getter
@Setter
@TableName("agent_step_dependencies")
public class AgentStepDependencyEntity {
    private Long runId;
    private Long stepId;
    private Long dependsOnStepId;
    private LocalDateTime createTime;
}
