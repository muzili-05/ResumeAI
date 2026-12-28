package com.resumeai.jobapplication.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.resumeai.jobapplication.model.JobApplicationStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 投递记录实体。 */
@TableName("job_applications")
@Getter
@Setter
public class JobApplicationEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String ownerUsername;
    private String company;
    private String jobTitle;
    private LocalDateTime appliedTime;
    private JobApplicationStatus status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
