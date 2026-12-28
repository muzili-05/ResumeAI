package com.resumeai.jobapplication.dto;

import com.resumeai.jobapplication.entity.JobApplicationEntity;
import com.resumeai.jobapplication.model.JobApplicationStatus;

import java.time.LocalDateTime;

/** 投递记录响应。 */
public record JobApplicationResponse(
        Long id,
        String company,
        String jobTitle,
        LocalDateTime appliedTime,
        JobApplicationStatus status,
        LocalDateTime updateTime
) {
    /** 由实体转换，不返回所有者。 */
    public static JobApplicationResponse from(JobApplicationEntity entity) {
        return new JobApplicationResponse(entity.getId(), entity.getCompany(), entity.getJobTitle(),
                entity.getAppliedTime(), entity.getStatus(), entity.getUpdateTime());
    }
}
