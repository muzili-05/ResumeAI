package com.resumeai.aijob.service;

import com.resumeai.aijob.dto.AiJobResponse;
import com.resumeai.aijob.dto.AiJobSummaryResponse;

import java.util.List;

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

    /** 列出当前用户某份简历最近的分析记录，新的在前。 */
    List<AiJobSummaryResponse> listByResume(Long resumeId, String username);

    AiJobResponse retry(Long id, String username);
}
