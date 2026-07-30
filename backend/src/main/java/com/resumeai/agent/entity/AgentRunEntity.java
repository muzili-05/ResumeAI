package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 一次完整 Career Agent 目标执行的持久化记录。 */
@Getter
@Setter
@TableName("agent_runs")
public class AgentRunEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long aiJobId;
    private String ownerUsername;
    private Long resumeId;
    private LocalDateTime resumeVersionTime;
    private String goalType;
    private String goalText;
    private String workflowVersion;
    private String status;
    /** 从 1 开始连续成功提交的最后步骤号，0 表示尚无检查点。 */
    private Integer checkpointStepNo;
    private Integer totalSteps;
    private Long finalArtifactId;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime startedTime;
    private LocalDateTime finishedTime;
    /** 只在重新调度时递增；与每个检查点都会变化的乐观锁版本分离。 */
    private Integer dispatchVersion;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
