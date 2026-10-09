package com.resumeai.aiclient;

import com.resumeai.aicontract.AiContract;
import com.resumeai.aicontract.AiModels;
import com.resumeai.aicontract.RagSearchRequest;
import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.logging.RequestIdContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

/** 无自动重试的内部 HTTP 客户端；一次业务调用只产生一次 AI 服务请求。 */
@Component
@Slf4j
public class RemoteCareerAiGateway implements CareerAiGateway {
    private final RestClient client;
    private final AiRuntimeProperties properties;

    @Autowired
    public RemoteCareerAiGateway(AiRuntimeProperties properties) {
        this.properties = properties;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.getRequestTimeoutMs()));
        this.client = RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(factory).build();
    }

    RemoteCareerAiGateway(AiRuntimeProperties properties, RestClient client) {
        this.properties = properties;
        this.client = client;
    }

    public AiModels.ResumeProfile parse(AiModels.ResumeParseRequest request) {
        return post(AiContract.RESUME_PARSE_PATH, request, new ParameterizedTypeReference<ApiResponse<AiModels.ResumeProfile>>() {});
    }
    public AiModels.ResumeOptimization optimize(AiModels.ResumeOptimizeRequest request) {
        return post(AiContract.RESUME_OPTIMIZE_PATH, request, new ParameterizedTypeReference<ApiResponse<AiModels.ResumeOptimization>>() {});
    }
    public AiModels.InterviewQuestion question(AiModels.InterviewQuestionRequest request) {
        return post(AiContract.INTERVIEW_QUESTION_PATH, request, new ParameterizedTypeReference<ApiResponse<AiModels.InterviewQuestion>>() {});
    }
    public AiModels.InterviewEvaluation evaluate(AiModels.InterviewEvaluationRequest request) {
        return post(AiContract.INTERVIEW_EVALUATE_PATH, request, new ParameterizedTypeReference<ApiResponse<AiModels.InterviewEvaluation>>() {});
    }
    public List<RagSearchResult> search(String query, Integer topK) {
        return post(AiContract.RAG_SEARCH_PATH, new RagSearchRequest(query, topK),
                new ParameterizedTypeReference<ApiResponse<List<RagSearchResult>>>() {});
    }

    private <T> T post(String endpoint, Object request, ParameterizedTypeReference<ApiResponse<T>> type) {
        String path = AiContract.BASE_PATH + endpoint;
        // 沿用当前 HTTP 请求或消息消费的请求标识，AI 服务日志才能与业务日志关联。
        String requestId = RequestIdContext.currentOrNew();
        long deadline = System.currentTimeMillis() + properties.getRequestTimeoutMs();
        try {
            ApiResponse<T> response = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .header(AiContract.TOKEN_HEADER, properties.getInternalToken())
                    .header(AiContract.REQUEST_ID_HEADER, requestId)
                    .header(AiContract.DEADLINE_HEADER, Long.toString(deadline))
                    .body(request).retrieve().body(type);
            if (response == null || !response.success() || response.data() == null) {
                throw new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR,
                        response == null || response.message() == null ? "AI 服务返回无效结果" : response.message());
            }
            return response.data();
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("event=ai_service_call_failed path={} requestId={} reason={}",
                    path, requestId, exception.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, "AI 服务暂时不可用");
        }
    }
}

