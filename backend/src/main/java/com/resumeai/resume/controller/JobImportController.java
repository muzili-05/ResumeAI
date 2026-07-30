package com.resumeai.resume.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.dto.BrowserJobImportRequest;
import com.resumeai.resume.model.BrowserImportToken;
import com.resumeai.resume.model.ImportedJob;
import com.resumeai.resume.service.BrowserImportTokenService;
import com.resumeai.resume.service.JobImportService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * JobImportController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequiredArgsConstructor
@Validated
public class JobImportController {
    private final BrowserImportTokenService tokenService;
    private final JobImportService jobImportService;

    /**
     * 执行 issueToken 对应的业务操作。
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping("/api/browser/import-token")
    public ApiResponse<BrowserImportToken> issueToken(Authentication authentication) {
        return ApiResponse.ok(tokenService.issue(authentication.getName()));
    }

    /**
     * 执行 importCurrentJob 对应的业务操作。
     *
     * @param importToken 浏览器脚本使用的短时导入令牌
     * @param request 当前职位页面提取出的岗位信息
     * @return 方法执行结果
     */
    @PostMapping("/api/browser/job-imports")
    public ApiResponse<ImportedJob> importCurrentJob(
            @RequestHeader(value = "X-ResumeAI-Import-Token", required = false) String importToken,
            @Valid @RequestBody BrowserJobImportRequest request
    ) {
        return ApiResponse.ok(jobImportService.importFromBrowser(importToken, request));
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping("/api/job-imports")
    public ApiResponse<List<ImportedJob>> list(Authentication authentication) {
        return ApiResponse.ok(jobImportService.list(authentication.getName()));
    }

    /**
     * 查询当前用户拥有的指定资源详情。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping("/api/job-imports/{id}")
    public ApiResponse<ImportedJob> detail(@PathVariable @Positive Long id, Authentication authentication) {
        ImportedJob job = jobImportService.findById(id, authentication.getName())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "导入的岗位不存在"));
        return ApiResponse.ok(job);
    }
}
