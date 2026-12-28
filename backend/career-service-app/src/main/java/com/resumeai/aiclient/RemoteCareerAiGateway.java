package com.resumeai.aiclient;

import com.resumeai.aicontract.AiContract;
import com.resumeai.aicontract.AiModels;
import com.resumeai.aicontract.KnowledgeDeleteRequest;
import com.resumeai.aicontract.KnowledgeIndexRequest;
import com.resumeai.aicontract.RagSearchRequest;
import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.observability.ResumeAiMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 无自动重试的内部 HTTP 客户端；一次业务调用只产生一次 AI 服务请求。
 *
 * <p>同时调用数受 {@code ai.runtime.max-concurrent-calls} 限制，名额不足时快速返回
 * {@link ErrorCode#AI_SERVICE_BUSY}，避免 AI 变慢时占满业务线程；知识检索使用单独的短超时。</p>
 */
@Component
@Slf4j
public class RemoteCareerAiGateway implements CareerAiGateway {
    private final RestClient client;
    private final RestClient searchClient;
    private final RestClient knowledgeClient;
    private final AiRuntimeProperties properties;
    private final Semaphore permits;
    private final ResumeAiMetrics metrics;

    @Autowired
    public RemoteCareerAiGateway(AiRuntimeProperties properties, ObjectProvider<ResumeAiMetrics> metrics) {
        this(properties,
                restClient(properties, properties.getRequestTimeoutMs()),
                restClient(properties, properties.getSearchTimeoutMs()),
                restClient(properties, properties.getKnowledgeTimeoutMs()),
                metrics.getIfAvailable());
    }

    RemoteCareerAiGateway(AiRuntimeProperties properties, RestClient client) {
        this(properties, client, client, client, null);
    }

    RemoteCareerAiGateway(AiRuntimeProperties properties, RestClient client, RestClient searchClient,
                          RestClient knowledgeClient, ResumeAiMetrics metrics) {
        this.properties = properties;
        this.client = client;
        this.searchClient = searchClient;
        this.knowledgeClient = knowledgeClient;
        this.metrics = metrics;
        this.permits = new Semaphore(properties.getMaxConcurrentCalls());
        if (metrics != null) {
            metrics.aiClientInFlight(() -> properties.getMaxConcurrentCalls() - permits.availablePermits());
        }
    }

    private static RestClient restClient(AiRuntimeProperties properties, int readTimeoutMs) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(factory).build();
    }

    public AiModels.ResumeProfile parse(AiModels.ResumeParseRequest request) {
        return generate(AiContract.RESUME_PARSE_PATH, request, null, new ParameterizedTypeReference<ApiResponse<AiModels.ResumeProfile>>() {});
    }
    public AiModels.ResumeOptimization optimize(AiModels.ResumeOptimizeRequest request, String username) {
        return generate(AiContract.RESUME_OPTIMIZE_PATH, request, username, new ParameterizedTypeReference<ApiResponse<AiModels.ResumeOptimization>>() {});
    }
    public AiModels.InterviewQuestion question(AiModels.InterviewQuestionRequest request, String username) {
        return generate(AiContract.INTERVIEW_QUESTION_PATH, request, username, new ParameterizedTypeReference<ApiResponse<AiModels.InterviewQuestion>>() {});
    }
    public AiModels.InterviewEvaluation evaluate(AiModels.InterviewEvaluationRequest request, String username) {
        return generate(AiContract.INTERVIEW_EVALUATE_PATH, request, username, new ParameterizedTypeReference<ApiResponse<AiModels.InterviewEvaluation>>() {});
    }
    public List<RagSearchResult> search(String query, Integer topK, String username) {
        return post(AiContract.RAG_SEARCH_PATH, new RagSearchRequest(query, topK), username,
                new ParameterizedTypeReference<ApiResponse<List<RagSearchResult>>>() {},
                searchClient, properties.getSearchTimeoutMs());
    }

    public int indexKnowledge(KnowledgeIndexRequest request) {
        return post(AiContract.KNOWLEDGE_INDEX_PATH, request, null,
                new ParameterizedTypeReference<ApiResponse<Integer>>() {},
                knowledgeClient, properties.getKnowledgeTimeoutMs());
    }
    public void deleteKnowledge(Long documentId) {
        post(AiContract.KNOWLEDGE_DELETE_PATH, new KnowledgeDeleteRequest(documentId), null,
                new ParameterizedTypeReference<ApiResponse<Boolean>>() {},
                knowledgeClient, properties.getKnowledgeTimeoutMs());
    }

    private <T> T generate(String endpoint, Object request, String knowledgeOwner, ParameterizedTypeReference<ApiResponse<T>> type) {
        return post(endpoint, request, knowledgeOwner, type, client, properties.getRequestTimeoutMs());
    }

    private <T> T post(String endpoint, Object request, String knowledgeOwner,
                       ParameterizedTypeReference<ApiResponse<T>> type,
                       RestClient target, int timeoutMs) {
        String path = AiContract.BASE_PATH + endpoint;
        // 沿用当前 HTTP 请求或消息消费的请求标识，AI 服务日志才能与业务日志关联。
        String requestId = RequestIdContext.currentOrNew();
        if (!acquirePermit()) {
            record(endpoint, "busy", 0);
            log.warn("AI 服务并发已满，拒绝本次调用：event=ai_service_busy path={} requestId={} maxConcurrentCalls={}",
                    path, requestId, properties.getMaxConcurrentCalls());
            throw new BusinessException(ErrorCode.AI_SERVICE_BUSY);
        }
        long startedAt = System.nanoTime();
        String result = "failed";
        try {
            long deadline = System.currentTimeMillis() + timeoutMs;
            ApiResponse<T> response = target.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .header(AiContract.TOKEN_HEADER, properties.getInternalToken())
                    .header(AiContract.REQUEST_ID_HEADER, requestId)
                    .header(AiContract.DEADLINE_HEADER, Long.toString(deadline))
                    .headers(headers -> {
                        if (knowledgeOwner != null) headers.set(AiContract.KNOWLEDGE_OWNER_HEADER, knowledgeOwner);
                    })
                    .body(request).retrieve().body(type);
            if (response == null || !response.success() || response.data() == null) {
                throw new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR,
                        response == null || response.message() == null ? "AI 服务返回无效结果" : response.message());
            }
            result = "success";
            return response.data();
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            if (isTimeout(exception)) result = "timeout";
            log.warn("调用 AI 服务失败：event=ai_service_call_failed path={} requestId={} reason={} result={}",
                    path, requestId, exception.getClass().getSimpleName(), result);
            throw new BusinessException(ErrorCode.UPSTREAM_SERVICE_ERROR, "AI 服务暂时不可用");
        } finally {
            permits.release();
            record(endpoint, result, (System.nanoTime() - startedAt) / 1_000_000);
        }
    }

    /** 读超时可能被 RestClient 包装多层（如提取响应体时），沿异常链查找。 */
    static boolean isTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    private boolean acquirePermit() {
        try {
            return permits.tryAcquire(properties.getAcquireTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void record(String endpoint, String result, long latencyMs) {
        if (metrics != null) metrics.aiClientCall(endpoint, result, latencyMs);
    }
}
