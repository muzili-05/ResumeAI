package com.resumeai.interview.client;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ResumeClient 隔离当前模块与其他能力模块之间的调用契约。
 */
@Component
@RequiredArgsConstructor
public class ResumeClient {
    private final ResumeService resumeService;

    /**
     * 查询当前用户拥有的指定资源详情。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    public ApiResponse<RemoteModels.ResumeDetail> detail(Long id, String username) {
        var resume = resumeService.findById(id, username)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在"));
        return ApiResponse.ok(new RemoteModels.ResumeDetail(
                resume.id(),
                resume.originalFilename(),
                resume.storedFilename(),
                resume.extractedText(),
                resume.parsedProfile(),
                resume.status().name(),
                resume.errorMessage(),
                resume.createdAt() == null ? null : resume.createdAt().toString(),
                resume.updatedAt() == null ? null : resume.updatedAt().toString()
        ));
    }
}
