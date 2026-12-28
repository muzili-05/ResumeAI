package com.resumeai.aicontract;

/**
 * 内部 AI 接口的版本、路径和请求头。调用方与服务方必须引用同一组常量，避免两侧各写一份字符串。
 *
 * <p>本包只允许依赖 JDK 与 Jakarta Validation，后续会原样迁入独立的 {@code ai-contract} Maven 模块。</p>
 */
public final class AiContract {
    public static final String VERSION = "v1";
    public static final String BASE_PATH = "/internal/" + VERSION;
    public static final String INTERNAL_PATH_PREFIX = "/internal/";

    public static final String RESUME_PARSE_PATH = "/resume/parse";
    public static final String RESUME_OPTIMIZE_PATH = "/resume/optimize";
    public static final String INTERVIEW_QUESTION_PATH = "/interview/question";
    public static final String INTERVIEW_EVALUATE_PATH = "/interview/evaluate";
    public static final String RAG_SEARCH_PATH = "/rag/search";
    public static final String KNOWLEDGE_INDEX_PATH = "/knowledge/index";
    public static final String KNOWLEDGE_DELETE_PATH = "/knowledge/delete";

    public static final String TOKEN_HEADER = "X-Internal-Service-Token";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String DEADLINE_HEADER = "X-Request-Deadline-Epoch-Ms";
    /** 检索时可以看到谁的个人资料；只由业务服务按登录身份填写，不能放进前端可传的请求体。 */
    public static final String KNOWLEDGE_OWNER_HEADER = "X-Knowledge-Owner";

    private AiContract() {
    }
}
