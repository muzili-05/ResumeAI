package com.resumeai.resume.service.impl;

import com.resumeai.analysisclient.AnalysisClient;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeAnalysisService;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * ResumeAnalysisServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@RequiredArgsConstructor
public class ResumeAnalysisServiceImpl implements ResumeAnalysisService {
    private final ResumeService resumeService;
    private final AnalysisClient analysisClient;
    private final ResumeCacheService cacheService;

    /**
     * 根据目标岗位描述生成简历优化结果。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param jd 方法调用所需的 jd 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public AnalysisModels.ResumeOptimization optimize(Long id, String jd, String username) {
        var resume = resumeService.findById(id, username)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在"));

        if (resume.status() != ResumeStatus.PARSED) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历尚未解析完成，请稍后重试"
            );
        }

        var cached = cacheService.getOptimization(
                username,
                id,
                resume.updatedAt(),
                jd
        );
        if (cached.isPresent()) {
            return cached.get();
        }

        var response = analysisClient.optimize(
                new AnalysisModels.ResumeOptimizeRequest(resume.extractedText(), jd));

        if (response == null || !response.success() || response.data() == null) {
            throw new BusinessException(
                    ErrorCode.UPSTREAM_SERVICE_ERROR,
                    response == null || response.message() == null ? "简历优化失败" : response.message()
            );
        }

        // 模型故障时的 LOCAL_DEMO 只是临时降级结果，不应缓存 30 分钟掩盖模型恢复。
        if (!"LOCAL_DEMO".equalsIgnoreCase(response.data().source())) {
            cacheService.putOptimization(
                    username,
                    id,
                    resume.updatedAt(),
                    jd,
                    response.data()
            );
        }
        return response.data();
    }
}
