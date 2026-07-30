package com.resumeai.resume.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * JobImportEntity 映射对应的数据库表结构。
 */
@TableName("job_imports")
@Getter
@Setter
public class JobImportEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String ownerUsername;
    private String jobTitle;
    private String companyName;
    private String jobDescription;
    private String sourceUrl;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
