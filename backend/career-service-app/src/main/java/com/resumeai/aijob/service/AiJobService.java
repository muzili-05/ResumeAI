package com.resumeai.aijob.service;

import com.resumeai.aijob.dto.AiJobResponse;

/**
 * AI 后台任务应用服务。
 */
public interface AiJobService {
    AiJobResponse createResumeOptimization(
            Long resumeId,
            String jobDescription,
            String username
    );

    AiJobResponse detail(Long id, String username);

    AiJobResponse retry(Long id, String username);
}
