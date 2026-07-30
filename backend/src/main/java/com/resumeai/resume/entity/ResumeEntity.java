package com.resumeai.resume.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ResumeEntity 映射对应的数据库表结构。
 */
@TableName("resumes")
@Getter
@Setter
public class ResumeEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String ownerUsername;
    private String originalFilename;
    private String storedFilename;
    private String filePath;
    private String originalText;
    private String parsedProfile;
    private String status;
    private String errorMessage;
    private BigDecimal score;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
