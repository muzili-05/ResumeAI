package com.resumeai.jobapplication.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.resumeai.jobapplication.model.JobApplicationStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 投递状态变更历史实体。 */
@TableName("job_application_status_history")
@Getter
@Setter
public class JobApplicationStatusHistoryEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long applicationId;
    private JobApplicationStatus fromStatus;
    private JobApplicationStatus toStatus;
    private LocalDateTime changeTime;
}
