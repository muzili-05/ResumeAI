package com.resumeai.resume.model;

import java.time.LocalDateTime;

/**
 * ResumeDetail 封装对应模块的数据或业务职责。
 */
public record ResumeDetail(
        Long id,
        String originalFilename,
        String storedFilename,
        String extractedText,
        String parsedProfile,
        ResumeStatus status,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
