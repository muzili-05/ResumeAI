package com.resumeai.resume.service;

import com.resumeai.analysisclient.AnalysisModels;

/**
 * Coordinates resume data with the in-process analysis capability.
 */
public interface ResumeAnalysisService {
    /**
     * 使用指定 JD 优化一份已经解析完成的简历。
     *
     * @param id 简历编号
     * @param jobDescription 目标岗位描述
     * @param username 当前用户名
     * @return 简历匹配与优化结果
     */
    AnalysisModels.ResumeOptimization optimize(
            Long id,
            String jobDescription,
            String username
    );
}
