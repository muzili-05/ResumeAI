package com.resumeai.agent.evidence;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 指向原始简历正文的不可变证据锚点。
 *
 * <p>语义标签与归一化事实属于版本化 Artifact，不写入本表，避免工具升级后覆盖
 * 同一个稳定 evidenceId 的原文含义。</p>
 */
@Getter
@Setter
@TableName("resume_evidence")
public class ResumeEvidenceEntity {
    @TableId
    private String evidenceId;
    private String ownerUsername;
    private Long resumeId;
    private String resumeContentVersion;
    private String sourceText;
    private String sourceTextSha256;
    private Integer sourceStartOffset;
    private Integer sourceEndOffset;
    private Integer sourceLineStart;
    private Integer sourceLineEnd;
    private Integer sourcePage;
    private LocalDateTime createTime;
}
