package com.resumeai.resume.controller;

import com.resumeai.aicontract.AiModels;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.api.PageResponse;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.dto.AnalyzeResumeRequest;
import com.resumeai.resume.dto.ResumeQuery;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.service.ResumeAnalysisService;
import com.resumeai.resume.service.ResumeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;

/**
 * ResumeController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequestMapping("/api/resumes")
@RequiredArgsConstructor
@Validated
@Slf4j
public class ResumeController {
    private final ResumeService resumeService;
    private final ResumeAnalysisService analysisService;

    /**
     * 重新解析当前用户一份解析失败的简历。
     *
     * @param id 简历编号
     * @param authentication 当前登录用户身份
     * @return 重置为解析中后的简历详情
     */
    @PostMapping("/{id}/reparse")
    public ApiResponse<ResumeDetail> reparse(@PathVariable @Positive Long id, Authentication authentication) {
        return ApiResponse.ok(resumeService.reparse(id, authentication.getName()));
    }

    /**
     * 上传并创建一份待解析简历。
     *
     * @param file 用户上传的 PDF 文件
     * @param authentication 当前登录用户身份
     * @return 方法执行结果
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ResumeDetail> upload(
            @RequestPart("file") MultipartFile file,
            Authentication authentication
    ) {
        return ApiResponse.ok(resumeService.upload(file, authentication.getName()));
    }

    /**
     * 删除当前用户拥有的指定资源。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable @Positive Long id, Authentication authentication) {
        resumeService.delete(id, authentication.getName());
        return ApiResponse.ok(null);
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param query 方法调用所需的 query 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping
    public ApiResponse<PageResponse<ResumeDetail>> list(
            @Valid @ModelAttribute ResumeQuery query,
            Authentication authentication
    ) {
        return ApiResponse.ok(resumeService.page(authentication.getName(), query));
    }

    /**
     * 查询当前用户拥有的指定资源详情。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @GetMapping("/{id}")
    public ApiResponse<ResumeDetail> detail(@PathVariable @Positive Long id, Authentication authentication) {
        ResumeDetail resume = resumeService.findById(id, authentication.getName())
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在"));
        return ApiResponse.ok(resume);
    }

    /**
     * 根据目标岗位描述生成简历优化结果。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param authentication 方法调用所需的 authentication 参数
     * @return 方法执行结果
     */
    @PostMapping({"/{id}/analysis", "/{id}/optimize"})
    public ApiResponse<AiModels.ResumeOptimization> optimize(
            @PathVariable @Positive Long id,
            @Valid @RequestBody AnalyzeResumeRequest request,
            Authentication authentication
    ) {
        return ApiResponse.ok(analysisService.optimize(
                id,
                request.jobDescription(),
                authentication.getName()
        ));
    }
}
