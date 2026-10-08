package com.resumeai.interview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * InterviewTurnEntity 映射对应的数据库表结构。
 */
@Getter
@Setter
@TableName("interview_turns")
public class InterviewTurnEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sessionId;
    private Integer turnNo;
    private String question;
    private String answer;
    private Integer score;
    private String feedback;
    private String strengths;
    private String improvements;
    private String evaluationSource;
    private LocalDateTime createTime;

}
