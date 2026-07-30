package com.resumeai.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * InterviewSessionEntity 映射对应的数据库表结构。
 */
@Getter
@Setter
@TableName("interview_sessions")
public class InterviewSessionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String ownerUsername;
    private Long resumeId;
    private String jobDescription;
    private String status;
    private String currentQuestion;
    private BigDecimal overallScore;
    private String summary;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

}
