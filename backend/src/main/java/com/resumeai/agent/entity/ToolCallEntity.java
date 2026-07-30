package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 一次实际工具调用的安全审计记录。
 *
 * <p>只保存契约、哈希、Artifact 引用和安全请求摘要；不保存 JWT、密钥、简历正文、
 * 完整 JD 或上游错误消息。</p>
 */
@Getter
@Setter
@TableName("tool_calls")
public class ToolCallEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Long stepId;
    private Integer attemptNo;
    private Integer callNo;
    private String executionToken;
    private String toolName;
    private String toolVersion;
    private String inputSchema;
    private String outputSchema;
    private String schemaVersion;
    private String status;
    private String inputHash;
    private String outputHash;
    private String requestSummaryJson;
    private Long resultArtifactId;
    private Integer modelCallCost;
    private String resultSource;
    private Long latencyMs;
    private String errorCode;
    private Boolean retryable;
    private LocalDateTime startedAt;
    private LocalDateTime deadlineAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
