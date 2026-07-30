package com.resumeai.resume.model;

import java.time.LocalDateTime;

/**
 * ImportedJob 封装对应模块的数据或业务职责。
 */
public record ImportedJob(
        Long id,
        String jobTitle,
        String companyName,
        String jobDescription,
        String sourceUrl,
        LocalDateTime createdAt
) {
}
