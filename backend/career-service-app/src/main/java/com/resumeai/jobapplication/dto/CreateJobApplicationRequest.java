package com.resumeai.jobapplication.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/** 新增投递请求。 */
public record CreateJobApplicationRequest(
        @NotBlank(message = "公司不能为空")
        @Size(max = 100, message = "公司不能超过 100 个字符")
        String company,

        @NotBlank(message = "岗位不能为空")
        @Size(max = 100, message = "岗位不能超过 100 个字符")
        String jobTitle,

        @NotNull(message = "投递时间不能为空")
        LocalDateTime appliedTime
) {
    /** 去掉公司和岗位首尾的空格。 */
    public CreateJobApplicationRequest {
        company = company == null ? null : company.trim();
        jobTitle = jobTitle == null ? null : jobTitle.trim();
    }
}
