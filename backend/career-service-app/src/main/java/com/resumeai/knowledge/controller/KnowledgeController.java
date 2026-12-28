package com.resumeai.knowledge.controller;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.PageResponse;
import com.resumeai.knowledge.dto.KnowledgeDocumentResponse;
import com.resumeai.knowledge.service.KnowledgeService;
import com.resumeai.knowledge.service.KnowledgeTextExtractor;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 个人知识库接口。 */
@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
@Validated
public class KnowledgeController {
    private final KnowledgeTextExtractor textExtractor;
    private final KnowledgeService service;

    /** 上传文档；提取文字放在事务外，不占用数据库连接。 */
    @PostMapping
    public ApiResponse<KnowledgeDocumentResponse> upload(
            @RequestPart("file") MultipartFile file,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.create(textExtractor.extract(file), authentication.getName()));
    }

    /** 分页查询本人的文档。 */
    @GetMapping
    public ApiResponse<PageResponse<KnowledgeDocumentResponse>> page(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
            Authentication authentication
    ) {
        return ApiResponse.ok(service.page(page, size, authentication.getName()));
    }

    /** 删除文档，向量在后台清理。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable @Positive Long id, Authentication authentication) {
        service.delete(id, authentication.getName());
        return ApiResponse.ok(null);
    }
}
