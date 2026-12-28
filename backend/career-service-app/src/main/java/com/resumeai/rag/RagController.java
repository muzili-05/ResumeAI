package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.aiclient.CareerAiGateway;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 知识检索入口，范围是公共资料加本人资料；检索、阈值和正文长度限制均由 career-ai-service 负责。 */
@RestController
@RequestMapping("/api/rag")
@Validated
public class RagController {
    private final CareerAiGateway aiGateway;

    public RagController(CareerAiGateway aiGateway) {
        this.aiGateway = aiGateway;
    }

    @GetMapping("/search")
    public ApiResponse<List<RagSearchResult>> search(
            @RequestParam @NotBlank @Size(max = 4000) String query,
            @RequestParam(required = false) @Min(1) @Max(20) Integer topK,
            Authentication authentication
    ) {
        return ApiResponse.ok(aiGateway.search(query, topK, authentication.getName()));
    }
}
