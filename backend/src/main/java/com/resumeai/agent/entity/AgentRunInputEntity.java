package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 一个 Agent Run 创建时冻结的输入指纹。
 *
 * <p>表中不保存完整简历或 JD，只保存可验证的内容版本和哈希；原文继续由各自的
 * 受权限保护业务表管理。</p>
 */
@Getter
@Setter
@TableName("agent_run_inputs")
public class AgentRunInputEntity {
    @TableId
    private Long runId;
    private String resumeContentVersion;
    private String resumeTextSha256;
    private String jdContentVersion;
    private String jdTextSha256;
    private String extractionVersion;
    private LocalDateTime createTime;
}
