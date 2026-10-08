package com.resumeai.aijob.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * AI 后台任务持久化实体。
 */
@TableName("ai_jobs")
@Getter
@Setter
public class AiJobEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String ownerUsername;
    private String jobType;
    private Long resumeId;
    private LocalDateTime resumeVersionTime;
    private String requestHash;
    private String promptVersion;
    private String modelName;
    private String jobDescription;
    private String status;
    private String resultJson;
    private String resultSource;
    private String errorCode;
    private String errorMessage;
    private Integer retryCount;
    private String executionToken;
    private Long latencyMs;
    private LocalDateTime startedTime;
    private LocalDateTime finishedTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
