package com.resumeai.resume.service;

import com.resumeai.aicontract.AiModels;

/**
 * 把简历数据交给进程内的 AI 分析能力处理。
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
    AiModels.ResumeOptimization optimize(
            Long id,
            String jobDescription,
            String username
    );
}
