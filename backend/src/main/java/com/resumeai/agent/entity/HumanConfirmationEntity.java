package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** A4 等待用户确认的不可混淆事实版本。 */
@Getter
@Setter
@TableName("human_confirmations")
public class HumanConfirmationEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Long stepId;
    private Long assessmentArtifactId;
    private String ownerUsername;
    private String claimId;
    private String claimType;
    private Integer claimIndex;
    private String claimText;
    private String claimTextSha256;
    private String reasonCode;
    private String question;
    private String optionsJson;
    private String answerJson;
    private String status;
    private Integer version;
    private String answeredBy;
    private LocalDateTime answeredTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
