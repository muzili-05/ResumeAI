package com.resumeai.jobapplication.dto;

import com.resumeai.jobapplication.model.JobApplicationStatus;
import jakarta.validation.constraints.NotNull;

/** 变更投递状态请求。 */
public record ChangeStatusRequest(@NotNull(message = "目标状态不能为空") JobApplicationStatus status) {
}
