package com.resumeai.resume.cache;

import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.resume.model.ResumeDetail;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * ResumeCacheService 定义对应领域对外暴露的业务能力。
 */
public interface ResumeCacheService {
    /**
     * 从缓存读取当前用户的简历详情。
     *
     * @param username 当前用户名
     * @param resumeId 简历编号
     * @return 命中时返回简历详情
     */
    Optional<ResumeDetail> getDetail(String username, Long resumeId);

    /**
     * 将简历详情写入缓存。
     *
     * @param username 当前用户名
     * @param detail 简历详情
     */
    void putDetail(String username, ResumeDetail detail);

    /**
     * 删除指定简历详情缓存。
     *
     * @param username 当前用户名
     * @param resumeId 简历编号
     */
    void evictDetail(String username, Long resumeId);

    /**
     * 读取与简历版本和 JD 同时匹配的优化缓存。
     *
     * @param username 当前用户名
     * @param resumeId 简历编号
     * @param resumeUpdatedAt 简历最后更新时间
     * @param jobDescription 目标岗位描述
     * @return 命中时返回优化结果
     */
    Optional<AnalysisModels.ResumeOptimization> getOptimization(
            String username,
            Long resumeId,
            LocalDateTime resumeUpdatedAt,
            String jobDescription
    );

    /**
     * 缓存一份简历针对特定 JD 的优化结果。
     *
     * @param username 当前用户名
     * @param resumeId 简历编号
     * @param resumeUpdatedAt 简历最后更新时间
     * @param jobDescription 目标岗位描述
     * @param optimization 优化结果
     */
    void putOptimization(
            String username,
            Long resumeId,
            LocalDateTime resumeUpdatedAt,
            String jobDescription,
            AnalysisModels.ResumeOptimization optimization
    );
}
