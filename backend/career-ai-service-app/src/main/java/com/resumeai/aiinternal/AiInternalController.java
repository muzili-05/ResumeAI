package com.resumeai.aiinternal;

import com.resumeai.aicontract.AiContract;
import com.resumeai.aicontract.AiModels;
import com.resumeai.aicontract.RagSearchRequest;
import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.rag.RagProperties;
import com.resumeai.rag.RagService;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 仅供 career-service 调用的版本化 AI 能力契约。 */
@RestController
@Validated
@RequestMapping(AiContract.BASE_PATH)
public class AiInternalController {
    private final AiCareerService aiCareerService;
    private final RagService ragService;
    private final RagProperties ragProperties;

    public AiInternalController(AiCareerService aiCareerService, RagService ragService, RagProperties ragProperties) {
        this.aiCareerService = aiCareerService;
        this.ragService = ragService;
        this.ragProperties = ragProperties;
    }

    @PostMapping(AiContract.RESUME_PARSE_PATH)
    ApiResponse<AiModels.ResumeProfile> parse(@Valid @RequestBody AiModels.ResumeParseRequest request) {
        return ApiResponse.ok(aiCareerService.parseResume(request.resumeText()));
    }

    @PostMapping(AiContract.RESUME_OPTIMIZE_PATH)
    ApiResponse<AiModels.ResumeOptimization> optimize(@Valid @RequestBody AiModels.ResumeOptimizeRequest request) {
        return ApiResponse.ok(aiCareerService.optimizeResume(request.resumeText(), request.jobDescription()));
    }

    @PostMapping(AiContract.INTERVIEW_QUESTION_PATH)
    ApiResponse<AiModels.InterviewQuestion> question(@Valid @RequestBody AiModels.InterviewQuestionRequest request) {
        return ApiResponse.ok(aiCareerService.nextQuestion(request));
    }

    @PostMapping(AiContract.INTERVIEW_EVALUATE_PATH)
    ApiResponse<AiModels.InterviewEvaluation> evaluate(@Valid @RequestBody AiModels.InterviewEvaluationRequest request) {
        return ApiResponse.ok(aiCareerService.evaluateAnswer(request));
    }

    @PostMapping(AiContract.RAG_SEARCH_PATH)
    ApiResponse<List<RagSearchResult>> search(@Valid @RequestBody RagSearchRequest request) {
        return ApiResponse.ok(ragService.search(request.query(), request.topK()).stream()
                .map(this::limitContent)
                .toList());
    }

    /** 检索正文长度由 AI 侧的 rag.max-result-content-chars 统一约束，调用方无需了解 RAG 配置。 */
    private RagSearchResult limitContent(RagSearchResult result) {
        String content = result.content();
        int maxLength = ragProperties.getMaxResultContentChars();
        if (content == null || content.length() <= maxLength) return result;
        return new RagSearchResult(result.id(), result.score(), content.substring(0, maxLength), result.source(), result.section());
    }
}
