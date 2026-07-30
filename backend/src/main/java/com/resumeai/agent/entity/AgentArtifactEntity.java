package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 成功步骤生成的不可变 JSON Artifact。 */
@Getter
@Setter
@TableName("agent_artifacts")
public class AgentArtifactEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Long producerStepId;
    private String artifactType;
    private Integer artifactVersion;
    private String contentJson;
    private String contentHash;
    private LocalDateTime createTime;
}
