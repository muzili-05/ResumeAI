package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** Agent 固定工作流中的一个可独立恢复步骤。 */
@Getter
@Setter
@TableName("agent_steps")
public class AgentStepEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Integer stepNo;
    private String stepType;
    private String status;
    private String inputSummary;
    private String outputSummary;
    private Long outputArtifactId;
    private Integer attemptCount;
    /** 当前执行租约；超时恢复会清空，阻止旧执行结果迟到覆盖。 */
    private String executionToken;
    private LocalDateTime startedTime;
    private LocalDateTime finishedTime;
    private Long latencyMs;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
