package com.resumeai.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * InterviewRecordEntity 映射对应的数据库表结构。
 */
@Getter
@Setter
@TableName("interview_records")
public class InterviewRecordEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String ownerUsername;
    private Long resumeId;
    private String question;
    private String answer;
    private BigDecimal score;
    private String feedback;
    private LocalDateTime createTime;
}
