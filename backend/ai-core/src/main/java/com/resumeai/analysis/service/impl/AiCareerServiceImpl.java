package com.resumeai.analysis.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.guardrail.FaithfulnessChecker;
import com.resumeai.guardrail.UntrustedInput;
import com.resumeai.observability.ResumeAiMetrics;
import com.resumeai.aicontract.AiModels.InterviewEvaluation;
import com.resumeai.aicontract.AiModels.InterviewEvaluationRequest;
import com.resumeai.aicontract.AiModels.InterviewQuestion;
import com.resumeai.aicontract.AiModels.InterviewQuestionRequest;
import com.resumeai.aicontract.AiModels.InterviewTurnContext;
import com.resumeai.aicontract.AiModels.EvidenceReference;
import com.resumeai.aicontract.AiModels.RequirementAnalysis;
import com.resumeai.aicontract.AiModels.RequirementCriterion;
import com.resumeai.aicontract.AiModels.ResumeOptimization;
import com.resumeai.aicontract.AiModels.ResumeProfile;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.modelgateway.ModelGateway;
import com.resumeai.modelgateway.ModelGatewayProperties;
import com.resumeai.modelgateway.ModelGatewayRequest;
import com.resumeai.rag.RagContextBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * AI 职业分析能力的默认实现。
 *
 * <p>负责构造不同业务场景的 Prompt、调用 DeepSeek、修正模型输出，
 * 并在外部模型不可用或结果不合法时执行确定性的本地规则降级。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiCareerServiceImpl implements AiCareerService {
    /** 已知技术词，供技能匹配与生成内容事实溯源共用。 */
    public static final List<String> KNOWN_SKILLS = List.of(
            "Java", "JavaScript", "TypeScript", "Python", "Go", "C#", "Spring Boot",
            "Spring Cloud", "MySQL", "Redis", "Docker", "Vue", "React", "Node.js",
            "JWT", "MyBatis", "MyBatis-Plus", "Kafka", "RabbitMQ", "RocketMQ",
            "Kubernetes", "Dubbo", "Nacos", "Elasticsearch", "Maven", "Git", "Jenkins",
            "Nginx", "JUnit", "Prometheus", "Grafana", "微服务", "Linux"
    );
    private static final List<String> NON_TECHNICAL_MATCH_TERMS = List.of(
            "抗压", "沟通", "责任心", "团队协作", "学习能力", "自驱", "表达能力",
            "communication", "teamwork", "pressure", "responsibility"
    );
    private static final List<String> NON_TECHNICAL_REQUIREMENT_TERMS = java.util.stream.Stream.concat(
            NON_TECHNICAL_MATCH_TERMS.stream(),
            java.util.stream.Stream.of("学历", "本科", "硕士", "专业", "年以上", "年经验", "带团队", "团队合作", "英语")
    ).toList();
    private static final Map<String, Integer> PRIORITY_WEIGHTS = Map.of("MUST", 3, "IMPORTANT", 2, "BONUS", 1);
    private static final Map<String, Double> STATUS_CREDITS = Map.of("MATCHED", 1.0, "PARTIAL", 0.5, "UNKNOWN", 0.0);
    private static final List<String> LOW_INFORMATION_ANSWER_TERMS = List.of(
            "不知道", "不清楚", "不会", "不了解", "没做过", "没有经验", "没经验",
            "随便", "无可奉告", "不知道怎么回答", "i don't know", "idk"
    );
    private static final String INTERVIEW_QUESTION_PROMPT = """
            你是技术面试官，面向校招和实习岗位，像真人面试一样口语化地提问。
            出题规则：
            1. 一次只问一个点，问题不超过 40 个字；不要用“另外”“以及”“同时”把几个问题连在一起。
            2. 不复述简历原句，不说“你在简历里提到……”，直接问做法、原因或后果。
            3. 追问优先：上一题是技术题且得分低于 60 或回答含糊时，换一个更具体、更小的问法追问同一个点（例如“具体是哪个类负责的？”），同一个点最多追问一次；回答答非所问时直接换话题，不要指责候选人。
            4. 上一题得分 60 及以上时，沿“原理 → 为什么这么选 → 出故障会怎样”往深一层问，或者换下一个话题。
            5. 不重复历史里已经问过的话题和问法。
            6. 难度按校招：问常见原理和候选人自己项目里的做法，不问源码细节和调优参数。
            基础题范围（只选简历或 JD 里出现过的技术）：
            - Java：面向对象三大特性、ArrayList 与 LinkedList、HashMap、线程池、synchronized 与 volatile、死锁、垃圾回收
            - Spring：IoC 与 Bean 生命周期、AOP、自动配置、事务传播与失效、Filter 与 Interceptor、Spring Security 过滤链
            - MySQL：索引与索引失效、慢查询排查、事务 ACID 与隔离级别
            - Redis：数据类型、持久化、缓存击穿穿透雪崩、分布式锁
            - RabbitMQ：消息丢失、重复消费与幂等、死信队列、消息堆积
            - 网络：TCP 与 UDP、三次握手、HTTP 与 WebSocket、SSE
            - 前端：Vue 解决的问题、组件通信、响应式原理、生命周期、状态管理
            - AI 应用：RAG 流程、幻觉、提示词注入、Token 预算、流式输出
            - 工程：Git 冲突、revert 与 reset、Docker 基本使用
            只返回 JSON：question、focusArea、reason、source；source 固定 DEEPSEEK。
            """;

    private final ModelGateway modelGateway;
    private final ObjectMapper objectMapper;
    private RagContextBuilder ragContextBuilder;
    private ModelGatewayProperties modelGatewayProperties = new ModelGatewayProperties();
    private ResumeAiMetrics metrics;

    /** 与模型网关共享总长度预算，独立构造服务时沿用默认值。 */
    @Autowired(required = false)
    public void setModelGatewayProperties(ModelGatewayProperties properties) {
        this.modelGatewayProperties = properties;
    }

    /** RAG 为可选能力，检索不可用时继续模型调用与本地规则降级。 */
    @Autowired(required = false)
    void setRagContextBuilder(RagContextBuilder ragContextBuilder) {
        this.ragContextBuilder = ragContextBuilder;
    }

    @Autowired(required = false)
    void setMetrics(ResumeAiMetrics metrics) {
        this.metrics = metrics;
    }

    /**
     * 用户提供的内容一律用标签分隔后再拼入 Prompt；命中提示注入特征时只记录规则名与来源，不记录原文、不拦截。
     */
    private String untrusted(String useCase, String source, String content) {
        List<String> hits = UntrustedInput.detectInjection(content);
        if (!hits.isEmpty()) {
            log.warn("疑似提示词注入：event=prompt_injection_suspected useCase={} source={} rules={}", useCase, source, hits);
            if (metrics != null) metrics.promptInjectionSuspected(useCase, source);
        }
        return UntrustedInput.wrap(source, content);
    }

    /**
     * 使用招聘顾问 Prompt 将简历文本解析为结构化资料。
     *
     * @param resumeText 简历纯文本
     * @return 标准化的简历资料；DeepSeek 不可用时返回本地规则结果
     */
    @Override
    public ResumeProfile parseResume(String resumeText) {
        String system = "你是资深技术招聘顾问。只返回 JSON，不要 Markdown。字段必须为 professionalSummary、skills、experiences、education、highlights、source。source 固定为 DEEPSEEK。";
        String user = "请结构化解析下面的简历。不要编造不存在的经历；skills/highlights 等字段必须是字符串数组。\n"
                + untrusted("resume_parse", UntrustedInput.RESUME, limit(resumeText));
        return ask(
                "resume_parse",
                system + UntrustedInput.POLICY,
                user,
                ResumeProfile.class,
                value -> normalizeProfile(value, resumeText),
                () -> fallbackProfile(resumeText)
        );
    }

    /**
     * 对比简历与 JD，生成匹配分数和修改建议。
     *
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     * @return 标准化的简历优化结果
     */
    @Override
    public ResumeOptimization optimizeResume(String resumeText, String jobDescription) {
        String system = """
                你是技术栈匹配与证据分析专家。只返回 JSON，不要 Markdown。顶层字段为 score、matchedSkills、missingSkills、optimizedSummary、rewrittenHighlights、suggestions、source、requirementAnalyses、evidence，source 固定为 DEEPSEEK。
                requirementAnalyses 中每项字段为 requirementId、requirementText、priority(MUST/IMPORTANT/BONUS)、status(MATCHED/PARTIAL/UNKNOWN)、declaredLevel、reason、criteria。
                criteria 中每项字段为 criterionId、criterionText、status(MATCHED/PARTIAL/UNKNOWN)、evidenceIds、closestSourceText、matchedTerms、missingTerms、reason。
                evidence 中每项字段为 evidenceId、sectionName、sourceText、sourceStart、sourceEnd。sourceText 必须逐字引用简历原文，禁止改写；sourceStart/sourceEnd 可填 0，服务端会重新定位。
                把每条 JD 技术要求拆成可独立核对的子要求，并说明已有证据和未说明部分。只拆要求原文里写出的内容，不补原文没写的深度、规模或场景要求；“A 或 B”“A/B”“至少一种”算一条子要求，满足其一即可。要求里的工作年限、学历不作为子要求核对，但这条要求本身和其中的技术词照常保留、照常拆分。
                子要求 status 判定：简历中有使用该技术或做过该事情的具体经历（项目、职责、结果）为 MATCHED；只在技能栏或名词列表里出现、没有具体经历为 PARTIAL；简历中找不到为 UNKNOWN。“了解、熟悉、精通、大流量、高并发”这类程度词不单独拆成子要求，也不因程度描述不够而判 PARTIAL。
                外部知识只帮助理解术语，不能作为候选人证据。不得虚构经历；没有原文证据时 status 必须为 UNKNOWN，evidenceIds 为空。
                score、matchedSkills、missingSkills 只能依据编程语言、框架、数据库、中间件、云原生和开发工具等技术栈计算；软技能、学历、工作年限不参与技术匹配分。
                optimizedSummary 和 rewrittenHighlights 是可以直接写进简历的文字，只写简历中已有的经历；缺失项、评价和建议只写进 suggestions。
                """;
        int inputBudget = ragInputBudget();
        String user = "逐项比较下面 JD 与简历中的技术要求，返回可追溯到原文的匹配证据和技术补强建议。\n"
                + untrusted("resume_optimize", UntrustedInput.JOB_DESCRIPTION, limit(jobDescription, inputBudget / 3)) + "\n"
                + untrusted("resume_optimize", UntrustedInput.RESUME, limit(resumeText, inputBudget - inputBudget / 3));
        // 逐条要求拆子要求并附证据，输出很长；2400 时多数响应在 JSON 中间被截断而整条降级。温度 0：同一份简历多次分析的分数要一致
        return ask("resume_optimize", system + UntrustedInput.POLICY + RagContextBuilder.KNOWLEDGE_POLICY, withKnowledge(user, jobDescription), 8_000, 0, ResumeOptimization.class,
                value -> normalizeOptimization(value, resumeText, jobDescription),
                () -> fallbackOptimization(resumeText, jobDescription));
    }

    /**
     * 根据简历、JD 和历史问答生成下一道面试题。
     *
     * @param request 当前面试上下文
     * @return 下一道面试题及考察方向
     */
    @Override
    public InterviewQuestion nextQuestion(InterviewQuestionRequest request) {
        String system = INTERVIEW_QUESTION_PROMPT + questionStage(safeHistory(request.history()).size());
        int inputBudget = ragInputBudget();
        String user = untrusted("interview_question", UntrustedInput.HISTORY, limit(toJson(recentHistory(request.history())), inputBudget / 4)) + "\n"
                + untrusted("interview_question", UntrustedInput.JOB_DESCRIPTION, limit(request.jobDescription(), inputBudget / 4)) + "\n"
                + untrusted("interview_question", UntrustedInput.RESUME, limit(request.resumeText(), inputBudget / 2));
        return ask("interview_question", system + UntrustedInput.POLICY + RagContextBuilder.KNOWLEDGE_POLICY,
                withKnowledge(user, request.jobDescription()), InterviewQuestion.class, this::normalizeQuestion,
                () -> fallbackQuestion(request));
    }

    /** 按已答题数给出本题阶段：先自我介绍，再深挖项目，最后问和项目相关的基础题。 */
    private String questionStage(int answered) {
        String stage;
        if (answered == 0) {
            stage = "开场。请候选人做简短的自我介绍，不问技术细节。";
        } else if (answered <= 2) {
            stage = "项目深挖。从简历项目里挑一个核心流程，让候选人讲自己怎么做的；上一题已在问项目时按规则 3、4 追问。";
        } else {
            stage = "基础知识。从基础题范围里选一个和前面项目话题相关的知识点问原理（例如项目用了 JWT 就问 Filter 与 Interceptor）；上一题回答含糊时按规则 3 追问。";
        }
        return "本题是第 " + (answered + 1) + " 题，阶段：" + stage + "\n";
    }

    /**
     * 根据多个评价维度对当前回答进行评分。
     *
     * @param request 当前问题、回答及面试上下文
     * @return 回答评分和改进建议
     */
    @Override
    public InterviewEvaluation evaluateAnswer(InterviewEvaluationRequest request) {
        String system = """
                你是严格的技术面试评分官。按准确性、相关性、技术深度、证据充分度和表达结构评分，必须拉开分数差异，禁止无依据给及格分。
                评分档位：0-20=无效、拒答、明显无关或胡乱回答；21-40=只复述概念且基本没有有效信息；41-59=部分相关但缺少技术细节和个人行动；60-74=基本正确且能说明做法；75-89=准确深入，包含取舍、个人贡献或量化结果；90-100=全面严谨且有可验证的高质量证据。
                回答包含“不知道/不会/随便”、重复字符或明显答非所问时不得超过 15 分；少于 20 个有效文字时不得超过 30 分；少于 40 个有效文字且缺少技术或项目证据时不得超过 40 分。
                只返回 JSON：score、feedback、strengths、improvements、followUpHint、source；score 为 0-100 整数，source 固定 DEEPSEEK。反馈必须与分数一致，不得把套话当作优点。
                """;
        // 问题和回答必须放在最前面。模型网关会对超长 Prompt 做最后一道长度保护，
        // 如果把长简历放在前面，真正需要评分的回答可能被截掉。
        int inputBudget = ragInputBudget();
        String user = untrusted("interview_evaluation", UntrustedInput.QUESTION, limit(request.question(), inputBudget / 5)) + "\n"
                + untrusted("interview_evaluation", UntrustedInput.ANSWER, limit(request.answer(), inputBudget / 2)) + "\n"
                + untrusted("interview_evaluation", UntrustedInput.HISTORY, limit(toJson(recentHistory(request.history())), inputBudget / 10)) + "\n"
                + untrusted("interview_evaluation", UntrustedInput.JOB_DESCRIPTION, limit(request.jobDescription(), inputBudget / 10)) + "\n"
                + untrusted("interview_evaluation", UntrustedInput.RESUME, limit(request.resumeText(), inputBudget / 10));
        return ask("interview_evaluation", system + UntrustedInput.POLICY + RagContextBuilder.KNOWLEDGE_POLICY,
                withKnowledge(user, request.question() + " " + request.jobDescription()), InterviewEvaluation.class,
                value -> normalizeEvaluation(value, request),
                () -> fallbackEvaluation(request));
    }

    /**
     * 执行统一的“远程 AI 调用—解析—标准化—本地降级”流程。
     *
     * @param system 系统提示词
     * @param user 用户提示词
     * @param type 目标返回类型
     * @param normalizer 业务结果标准化函数
     * @param fallback 本地降级结果提供者
     * @param <T> AI 返回的业务类型
     * @return 可直接交给上层业务使用的结果
     */
    private <T> T ask(
            String useCase,
            String system,
            String user,
            Class<T> type,
            Function<T, T> normalizer,
            Supplier<T> fallback
    ) {
        return ask(useCase, system, user, 1_200, 0.35, type, normalizer, fallback);
    }

    private <T> T ask(
            String useCase,
            String system,
            String user,
            int maxOutputTokens,
            double temperature,
            Class<T> type,
            Function<T, T> normalizer,
            Supplier<T> fallback
    ) {
        Optional<String> content = modelGateway.chatJson(new ModelGatewayRequest(
                        useCase, system, user, maxOutputTokens, temperature))
                .map(result -> result.content());
        if (content.isPresent()) {
            try {
                return normalizer.apply(readAiResponse(content.get(), type));
            } catch (Exception exception) {
                log.warn("DeepSeek 返回的 JSON 无法规范化，改用本地兜底结果", exception);
            }
        }
        log.warn("AI 结果不可用，改用兜底结果：event=ai_fallback_used responseType={}", type.getSimpleName());
        return fallback.get();
    }

    /** 为知识保留最多四分之一预算，避免网关截掉尾部 RAG 或长 JD 挤掉简历证据。 */
    private int ragInputBudget() {
        return Math.max(1, modelGatewayProperties.getMaxPromptChars() * 3 / 4 - 100);
    }

    private String withKnowledge(String userPrompt, String query) {
        int maxChars = modelGatewayProperties.getMaxPromptChars();
        String context = ragContextBuilder == null ? "" : ragContextBuilder.build(query, maxChars / 4);
        return limit(userPrompt, maxChars - context.length()) + context;
    }

    /**
     * 大模型偶尔会把本应为字符串数组的字段返回为对象数组。
     * 例如 experiences 可能是 [{"company":"...","role":"..."}]。
     * 在映射到业务 DTO 前统一拍平成可展示的字符串，避免一次格式波动导致整次解析降级。
     *
     * @param content 模型返回的原始 JSON 内容
     * @param type 目标业务类型
     * @param <T> 目标业务类型参数
     * @return 映射完成的业务对象
     * @throws Exception JSON 不是对象或无法映射到目标类型时抛出
     */
    private <T> T readAiResponse(String content, Class<T> type) throws Exception {
        JsonNode root = objectMapper.readTree(cleanJson(content));
        if (!(root instanceof ObjectNode objectNode)) {
            throw new IllegalArgumentException("AI response must be a JSON object");
        }
        normalizeStringListFields(objectNode, stringListFields(type));
        return objectMapper.treeToValue(objectNode, type);
    }

    /**
     * 获取指定返回类型中应当被规范为字符串数组的字段。
     *
     * @param type AI 业务返回类型
     * @return 需要执行数组容错处理的字段名
     */
    private Collection<String> stringListFields(Class<?> type) {
        if (type == ResumeProfile.class) {
            return List.of("skills", "experiences", "education", "highlights");
        }
        if (type == ResumeOptimization.class) {
            return List.of("matchedSkills", "missingSkills", "rewrittenHighlights", "suggestions");
        }
        if (type == InterviewEvaluation.class) {
            return List.of("strengths", "improvements");
        }
        return List.of();
    }

    /**
     * 将指定字段的字符串、对象或嵌套数组统一转换为字符串数组。
     *
     * @param root AI 返回的 JSON 对象
     * @param fieldNames 需要标准化的字段名
     */
    private void normalizeStringListFields(ObjectNode root, Collection<String> fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode rawValue = root.get(fieldName);
            if (rawValue == null || rawValue.isNull()) {
                continue;
            }
            ArrayNode normalized = objectMapper.createArrayNode();
            if (rawValue.isArray()) {
                rawValue.forEach(item -> addTextValue(normalized, item));
            } else {
                addTextValue(normalized, rawValue);
            }
            root.set(fieldName, normalized);
        }
    }

    /**
     * 将一个 JSON 值转换成非空文本并加入目标数组。
     *
     * @param target 目标 JSON 数组
     * @param value 待转换的 JSON 值
     */
    private void addTextValue(ArrayNode target, JsonNode value) {
        String text = flattenJsonValue(value);
        if (!text.isBlank()) {
            target.add(text);
        }
    }

    /**
     * 递归拍平 JSON 标量、数组或对象，生成适合页面展示的文本。
     *
     * @param value 待拍平的 JSON 值
     * @return 去除空值后拼接的文本
     */
    private String flattenJsonValue(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isValueNode()) {
            return value.asText().trim();
        }
        if (value.isArray()) {
            List<String> parts = new ArrayList<>();
            value.forEach(item -> {
                String text = flattenJsonValue(item);
                if (!text.isBlank()) {
                    parts.add(text);
                }
            });
            return String.join("；", parts);
        }
        List<String> parts = new ArrayList<>();
        value.fields().forEachRemaining(entry -> {
            String text = flattenJsonValue(entry.getValue());
            if (!text.isBlank()) {
                parts.add(entry.getKey() + "：" + text);
            }
        });
        return String.join("；", parts);
    }

    /**
     * 清洗简历解析结果，补齐缺省字段并限制列表长度。
     *
     * @param value DeepSeek 返回的简历资料
     * @return 可安全使用的简历资料
     */
    private ResumeProfile normalizeProfile(ResumeProfile value, String resumeText) {
        if (value == null) {
            throw new IllegalArgumentException("AI 简历解析结果为空");
        }
        List<String> skills = mergeKnownSkills(safeList(value.skills()), resumeText);
        recordUnsupportedClaims("resume_parse", resumeText, value.professionalSummary(), value.highlights());
        return new ResumeProfile(
                textOrDefault(value.professionalSummary(), "待补充职业概述"),
                skills,
                safeList(value.experiences()),
                safeList(value.education()),
                safeList(value.highlights()),
                "DEEPSEEK"
        );
    }

    /**
     * 清洗简历优化结果，并将分数限制在有效范围内。
     *
     * @param value DeepSeek 返回的优化结果
     * @return 可安全使用的优化结果
     */
    private ResumeOptimization normalizeOptimization(ResumeOptimization value, String resumeText, String jobDescription) {
        if (value == null) {
            throw new IllegalArgumentException("AI 简历优化结果为空");
        }
        SkillMatch match = matchSkills(resumeText, jobDescription);
        List<String> suggestions = technicalSuggestions(value.suggestions(), match.missing());
        List<EvidenceReference> evidence = normalizeEvidence(value.evidence(), resumeText);
        Set<String> evidenceIds = evidence.stream().map(EvidenceReference::evidenceId)
                .collect(java.util.stream.Collectors.toSet());
        List<RequirementAnalysis> requirements = normalizeRequirements(
                value.requirementAnalyses(), evidenceIds);
        int score = requirementScore(requirements, match.score());
        if (requirements.isEmpty()) {
            requirements = fallbackRequirements(resumeText, jobDescription, match, evidence);
        }
        recordUnsupportedClaims("resume_optimize", resumeText, value.optimizedSummary(), value.rewrittenHighlights());
        return new ResumeOptimization(
                score,
                match.matched(),
                match.missing(),
                textOrDefault(value.optimizedSummary(), "请突出与目标岗位相关的真实项目经历。"),
                safeList(value.rewrittenHighlights()),
                suggestions,
                "DEEPSEEK",
                requirements,
                evidence
        );
    }

    /** 只保留能在简历原文中定位到的证据，并把引用换成原文片段和真实位置。 */
    private List<EvidenceReference> normalizeEvidence(List<EvidenceReference> values, String resumeText) {
        if (values == null || resumeText == null) return List.of();
        List<EvidenceReference> result = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (EvidenceReference value : values) {
            if (value == null || isBlank(value.evidenceId()) || isBlank(value.sourceText())) continue;
            int[] range = locateIgnoringWhitespace(resumeText, value.sourceText());
            if (range == null || !ids.add(value.evidenceId().trim())) continue;
            result.add(new EvidenceReference(
                    value.evidenceId().trim(),
                    textOrDefault(value.sectionName(), "简历原文"),
                    resumeText.substring(range[0], range[1]),
                    range[0],
                    range[1]
            ));
            if (result.size() >= 40) break;
        }
        return List.copyOf(result);
    }

    /**
     * 原文和引用都去掉空白后查找引用，返回它在原文中的 [起, 止) 位置，找不到返回 null。
     * PDF 抽出的简历会在句子中间硬换行，模型引用整句时常把换行删掉或换成空格，精确查找会把真实证据丢掉。
     */
    private static int[] locateIgnoringWhitespace(String text, String quote) {
        StringBuilder compact = new StringBuilder(text.length());
        int[] origin = new int[text.length()];
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) continue;
            origin[compact.length()] = i;
            compact.append(c);
        }
        String target = quote.replaceAll("\\p{javaWhitespace}+", "");
        int start = compact.indexOf(target);
        if (start < 0) return null;
        return new int[]{origin[start], origin[start + target.length() - 1] + 1};
    }

    private List<RequirementAnalysis> normalizeRequirements(
            List<RequirementAnalysis> values,
            Set<String> validEvidenceIds
    ) {
        if (values == null) return List.of();
        List<RequirementAnalysis> result = new ArrayList<>();
        int requirementIndex = 0;
        for (RequirementAnalysis value : values) {
            if (value == null || isBlank(value.requirementText())) continue;
            requirementIndex++;
            String requirementId = textOrDefault(value.requirementId(), "REQ-" + requirementIndex);
            List<RequirementCriterion> criteria = new ArrayList<>();
            int criterionIndex = 0;
            if (value.criteria() != null) {
                for (RequirementCriterion criterion : value.criteria()) {
                    if (criterion == null || isBlank(criterion.criterionText())) continue;
                    criterionIndex++;
                    List<String> referenced = safeList(criterion.evidenceIds()).stream()
                            .filter(validEvidenceIds::contains).toList();
                    String status = normalizeMatchStatus(criterion.status(), referenced);
                    criteria.add(new RequirementCriterion(
                            textOrDefault(criterion.criterionId(), requirementId + "-C" + criterionIndex),
                            criterion.criterionText().trim(),
                            status,
                            referenced,
                            criterion.closestSourceText() == null ? "" : criterion.closestSourceText().trim(),
                            safeList(criterion.matchedTerms()),
                            safeList(criterion.missingTerms()),
                            textOrDefault(criterion.reason(), status.equals("UNKNOWN")
                                    ? "简历中未找到能够支撑该要求的原文证据。"
                                    : "根据已定位的简历原文判断。")
                    ));
                    if (criteria.size() >= 12) break;
                }
            }
            String status = normalizeRequirementStatus(value.status(), criteria);
            result.add(new RequirementAnalysis(
                    requirementId,
                    value.requirementText().trim(),
                    normalizePriority(value.priority()),
                    status,
                    textOrDefault(value.declaredLevel(), "未明确"),
                    textOrDefault(value.reason(), "根据简历原文证据判断。"),
                    List.copyOf(criteria)
            ));
            if (result.size() >= 20) break;
        }
        return List.copyOf(result);
    }

    private String normalizeMatchStatus(String value, List<String> evidenceIds) {
        String status = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("MATCHED", "PARTIAL", "UNKNOWN").contains(status)) {
            return evidenceIds.isEmpty() ? "UNKNOWN" : "PARTIAL";
        }
        if (evidenceIds.isEmpty() && "MATCHED".equals(status)) return "UNKNOWN";
        return status;
    }

    private String normalizeRequirementStatus(String value, List<RequirementCriterion> criteria) {
        if (!criteria.isEmpty()) {
            long matched = criteria.stream().filter(item -> "MATCHED".equals(item.status())).count();
            long unknown = criteria.stream().filter(item -> "UNKNOWN".equals(item.status())).count();
            if (matched == criteria.size()) return "MATCHED";
            if (unknown == criteria.size()) return "UNKNOWN";
            return "PARTIAL";
        }
        return normalizeMatchStatus(value, List.of());
    }

    /** 按核对后的技术要求加权计分（MUST 3、IMPORTANT 2、BONUS 1；MATCHED 1、PARTIAL 0.5）；没有可计分的技术要求时沿用关键词匹配分。 */
    private int requirementScore(List<RequirementAnalysis> requirements, int keywordScore) {
        double weighted = 0;
        int totalWeight = 0;
        for (RequirementAnalysis requirement : requirements) {
            if (!isTechnicalRequirement(requirement.requirementText())) continue;
            int weight = PRIORITY_WEIGHTS.get(requirement.priority());
            weighted += weight * STATUS_CREDITS.getOrDefault(requirement.status(), 0.0);
            totalWeight += weight;
        }
        return totalWeight == 0 ? keywordScore : (int) Math.round(weighted * 100 / totalWeight);
    }

    /** 只提到软技能、学历或年限而没有技术词的要求不参与技术匹配分；“3 年以上 Java 经验”含技术词，仍计分。 */
    private boolean isTechnicalRequirement(String requirementText) {
        String lower = requirementText.toLowerCase(Locale.ROOT);
        return NON_TECHNICAL_REQUIREMENT_TERMS.stream().noneMatch(lower::contains)
                || KNOWN_SKILLS.stream().anyMatch(skill -> containsSkill(lower, skill));
    }

    private String normalizePriority(String value) {
        String priority = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        return Set.of("MUST", "IMPORTANT", "BONUS").contains(priority) ? priority : "IMPORTANT";
    }

    private List<RequirementAnalysis> fallbackRequirements(
            String resumeText,
            String jobDescription,
            SkillMatch match,
            List<EvidenceReference> evidence
    ) {
        List<RequirementAnalysis> requirements = new ArrayList<>();
        int index = 0;
        for (String skill : detectKnownSkills(jobDescription)) {
            index++;
            List<EvidenceReference> related = evidence.stream()
                    .filter(item -> containsSkill(item.sourceText().toLowerCase(Locale.ROOT), skill))
                    .toList();
            boolean matched = match.matched().contains(skill) && !related.isEmpty();
            String status = matched ? "MATCHED" : "UNKNOWN";
            requirements.add(new RequirementAnalysis(
                    "REQ-" + index,
                    "掌握 " + skill + " 相关技术",
                    index <= 3 ? "MUST" : "IMPORTANT",
                    status,
                    "未明确",
                    matched ? "简历原文明确提到了该技术。" : "简历中未找到能够支撑该要求的原文证据。",
                    List.of(new RequirementCriterion(
                            "REQ-" + index + "-C1",
                            skill + " 的实际使用",
                            status,
                            related.stream().map(EvidenceReference::evidenceId).toList(),
                            related.isEmpty() ? "" : related.get(0).sourceText(),
                            matched ? List.of(skill) : List.of(),
                            matched ? List.of() : List.of(skill),
                            matched ? "原文中能够定位到该技术。" : "原文中没有相关描述。"
                    ))
            ));
        }
        return List.copyOf(requirements);
    }

    private List<EvidenceReference> buildLocalEvidence(String resumeText, List<String> skills) {
        if (resumeText == null || resumeText.isBlank()) return List.of();
        List<EvidenceReference> result = new ArrayList<>();
        int index = 0;
        for (String skill : skills) {
            int position = resumeText.toLowerCase(Locale.ROOT).indexOf(skill.toLowerCase(Locale.ROOT));
            if (position < 0) continue;
            int lineStart = Math.max(resumeText.lastIndexOf('\n', position), resumeText.lastIndexOf('\r', position));
            lineStart = lineStart < 0 ? 0 : lineStart + 1;
            int nextLf = resumeText.indexOf('\n', position);
            int nextCr = resumeText.indexOf('\r', position);
            int lineEnd = nextLf < 0 ? resumeText.length() : nextLf;
            if (nextCr >= 0) lineEnd = Math.min(lineEnd, nextCr);
            String quote = resumeText.substring(lineStart, lineEnd).trim();
            if (quote.isBlank()) continue;
            int exactStart = resumeText.indexOf(quote, lineStart);
            index++;
            result.add(new EvidenceReference(
                    "E" + index,
                    "简历原文",
                    quote,
                    exactStart,
                    exactStart + quote.length()
            ));
        }
        return List.copyOf(result);
    }

    /**
     * 校验并清洗生成的面试题。
     *
     * @param value DeepSeek 返回的面试题
     * @return 可安全展示的面试题
     */
    private InterviewQuestion normalizeQuestion(InterviewQuestion value) {
        if (value == null || isBlank(value.question())) {
            throw new IllegalArgumentException("AI 面试题为空");
        }
        return new InterviewQuestion(
                value.question().trim(),
                textOrDefault(value.focusArea(), "项目经验"),
                textOrDefault(value.reason(), "验证候选人的项目理解和表达能力"),
                "DEEPSEEK"
        );
    }

    /**
     * 清洗面试评价并限制评分范围。
     *
     * @param value DeepSeek 返回的面试评价
     * @return 可安全展示和保存的评价
     */
    private InterviewEvaluation normalizeEvaluation(
            InterviewEvaluation value,
            InterviewEvaluationRequest request
    ) {
        if (value == null) {
            throw new IllegalArgumentException("AI 面试评分结果为空");
        }
        int modelScore = clampScore(value.score());
        int calibratedScore = calibrateEvaluationScore(request.answer(), modelScore);
        boolean lowInformation = isLowInformationAnswer(request.answer());
        boolean scoreCapped = calibratedScore < modelScore;
        List<String> improvements = safeList(value.improvements());
        if (scoreCapped) {
            improvements = prependImprovement(
                    improvements,
                    lowInformation
                            ? "请正面回答问题，并提供真实的技术或项目信息"
                            : "回答过于简略，请补充具体场景、个人行动、技术细节和结果"
            );
        }
        return new InterviewEvaluation(
                calibratedScore,
                lowInformation
                        ? "回答缺少与问题相关的有效信息，暂时无法证明技术能力。"
                        : textOrDefault(value.feedback(), "回答基本切题，请继续补充项目细节。"),
                lowInformation ? List.of() : safeList(value.strengths()),
                improvements,
                textOrDefault(value.followUpHint(), "继续追问项目难点和技术取舍"),
                "DEEPSEEK"
        );
    }

    /**
     * 对模型评分增加确定性的质量上限，防止短句、拒答和无意义内容稳定落在及格线附近。
     */
    private int calibrateEvaluationScore(String answer, int modelScore) {
        String normalized = answer == null ? "" : answer.trim();
        long effectiveLength = normalized.codePoints().filter(Character::isLetterOrDigit).count();
        if (isLowInformationAnswer(normalized)) {
            return Math.min(modelScore, 10);
        }
        if (effectiveLength < 20) {
            return Math.min(modelScore, 30);
        }
        boolean hasEvidence = normalized.matches(".*\\d+.*")
                || containsAny(normalized, "背景", "目标", "负责", "行动", "结果", "取舍", "优化", "故障", "指标")
                || !detectKnownSkills(normalized).isEmpty();
        if (effectiveLength < 40) {
            return Math.min(modelScore, hasEvidence ? 50 : 40);
        }
        if (effectiveLength < 80 && !hasEvidence) {
            return Math.min(modelScore, 55);
        }
        return modelScore;
    }

    /** 判断回答是否属于明确拒答、敷衍回答或重复字符。 */
    private boolean isLowInformationAnswer(String answer) {
        String normalized = answer == null ? "" : answer.trim().toLowerCase(Locale.ROOT);
        if (LOW_INFORMATION_ANSWER_TERMS.stream().anyMatch(normalized::contains)) {
            return true;
        }
        List<Integer> effectiveCodePoints = normalized.codePoints()
                .filter(Character::isLetterOrDigit)
                .boxed()
                .toList();
        if (effectiveCodePoints.size() < 10) {
            return false;
        }
        long distinctCount = effectiveCodePoints.stream().distinct().count();
        return distinctCount <= Math.max(3, effectiveCodePoints.size() / 5);
    }

    /** 在保留模型建议的同时，把确定性校准原因放到第一项。 */
    private List<String> prependImprovement(List<String> improvements, String first) {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        merged.add(first);
        merged.addAll(improvements);
        return merged.stream().limit(20).toList();
    }

    /**
     * 清理字符串列表中的空元素，并限制最多返回二十项。
     *
     * @param values 原始字符串列表
     * @return 不可变的安全列表
     */
    private List<String> safeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .limit(20)
                .toList();
    }

    /**
     * 把简历原文中明确出现的内置技能补回模型结果，避免模型漏掉输入中已经存在的关键词。
     * 该步骤只做“证据存在则补齐”，不推断、不扩写未知技能。
     *
     * @param modelSkills 模型返回的技能
     * @param resumeText 简历原文
     * @return 去重后的技能列表
     */
    private List<String> mergeKnownSkills(List<String> modelSkills, String resumeText) {
        return mergeSkillLists(modelSkills, detectKnownSkills(resumeText));
    }

    /**
     * 合并技能列表。若已有条目包含规范技能名，例如“framework：Spring Boot”，则不再重复追加
     * “Spring Boot”。
     *
     * @param primary 优先保留的技能列表
     * @param supplements 待补齐的规范技能
     * @return 去重后的技能列表
     */
    private List<String> mergeSkillLists(List<String> primary, List<String> supplements) {
        List<String> result = new ArrayList<>();
        List<String> normalized = new ArrayList<>();
        for (String value : primary) {
            if (isBlank(value)) {
                continue;
            }
            String text = value.trim();
            result.add(text);
            normalized.add(text.toLowerCase(Locale.ROOT));
        }
        for (String skill : supplements) {
            if (isBlank(skill)) {
                continue;
            }
            String normalizedSkill = skill.trim().toLowerCase(Locale.ROOT);
            boolean alreadyPresent = normalized.stream().anyMatch(value -> value.contains(normalizedSkill));
            if (!alreadyPresent) {
                result.add(skill.trim());
                normalized.add(normalizedSkill);
            }
        }
        return result.stream().limit(20).toList();
    }

    /** 模型正常返回与本地降级使用相同的技能集合和评分规则。 */
    private SkillMatch matchSkills(String resumeText, String jobDescription) {
        List<String> jdSkills = detectKnownSkills(jobDescription);
        Set<String> resumeSkills = new LinkedHashSet<>(detectKnownSkills(resumeText));
        List<String> matched = jdSkills.stream().filter(resumeSkills::contains).toList();
        List<String> missing = jdSkills.stream().filter(skill -> !resumeSkills.contains(skill)).toList();
        int score = jdSkills.isEmpty() ? 0 : Math.round(matched.size() * 100F / jdSkills.size());
        return new SkillMatch(matched, missing, score);
    }

    private record SkillMatch(List<String> matched, List<String> missing, int score) {}

    /**
     * 过滤模型返回的软技能建议；技术栈缺失时补充一条可执行且不鼓励造假的建议。
     */
    private List<String> technicalSuggestions(
            List<String> modelSuggestions,
            List<String> missingSkills
    ) {
        List<String> suggestions = safeList(modelSuggestions).stream()
                .filter(value -> {
                    String normalized = value.toLowerCase(Locale.ROOT);
                    return NON_TECHNICAL_MATCH_TERMS.stream()
                            .noneMatch(normalized::contains);
                })
                .toList();
        if (!suggestions.isEmpty()) {
            return suggestions;
        }
        if (!missingSkills.isEmpty()) {
            return List.of(
                    "JD 需要但简历未体现的技术栈："
                            + String.join("、", missingSkills)
                            + "。仅补充真实掌握并能用项目证明的技术。"
            );
        }
        return List.of("技术栈与目标岗位基本匹配，请优先展示相关项目中的实际应用和结果。");
    }

    /**
     * 将评分限制在 0 到 100 之间。
     *
     * @param score 原始评分
     * @return 修正后的评分
     */
    private int clampScore(int score) {
        return Math.max(0, Math.min(100, score));
    }

    /**
     * 返回去除首尾空白的文本，空值时返回默认内容。
     *
     * @param value 原始文本
     * @param fallback 默认文本
     * @return 有效文本
     */
    private String textOrDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }

    /**
     * 判断文本是否为空或仅包含空白字符。
     *
     * @param value 待检查文本
     * @return 文本为空时返回 {@code true}
     */
    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 在 AI 不可用时使用关键词和有效文本行生成基础简历资料。
     *
     * @param resumeText 简历纯文本
     * @return 来源标记为 LOCAL_DEMO 的简历资料
     */
    private ResumeProfile fallbackProfile(String resumeText) {
        List<String> skills = detectKnownSkills(resumeText);
        List<String> lines = meaningfulLines(resumeText);
        return new ResumeProfile(
                lines.isEmpty() ? "待补充职业概述" : lines.get(0),
                skills,
                lines.stream().filter(line -> containsAny(line, "项目", "负责", "开发", "设计")).limit(5).toList(),
                lines.stream().filter(line -> containsAny(line, "大学", "学院", "本科", "硕士", "专业")).limit(3).toList(),
                lines.stream().filter(line -> containsAny(line, "%", "提升", "优化", "降低", "完成")).limit(5).toList(),
                "LOCAL_DEMO"
        );
    }

    /**
     * 在 AI 不可用时根据技能交集估算匹配度并生成固定建议。
     *
     * @param resumeText 简历纯文本
     * @param jd 目标岗位描述
     * @return 来源标记为 LOCAL_DEMO 的简历优化结果
     */
    private ResumeOptimization fallbackOptimization(String resumeText, String jd) {
        SkillMatch match = matchSkills(resumeText, jd);
        List<String> matched = match.matched();
        List<String> missing = match.missing();
        List<String> suggestions = new ArrayList<>();
        if (!matched.isEmpty()) {
            suggestions.add("优先展示 " + String.join("、", matched)
                    + " 在真实项目中的应用场景和结果。");
        }
        if (!missing.isEmpty()) {
            suggestions.add("JD 关注但简历证据不足：" + String.join("、", missing) + "；只补充真实掌握的内容。");
        }
        if (matched.isEmpty() && missing.isEmpty()) {
            suggestions.add("当前 JD 中未识别到可比较的技术栈，请补充明确的语言、框架、数据库或中间件要求。");
        }
        List<String> highlights = meaningfulLines(resumeText).stream()
                .filter(line -> containsAny(line, "负责", "开发", "设计", "优化"))
                .limit(4)
                .map(line -> "围绕目标岗位重写：" + line)
                .toList();
        List<EvidenceReference> evidence = buildLocalEvidence(resumeText, matched);
        return new ResumeOptimization(
                match.score(),
                matched,
                missing,
                "具备 " + (matched.isEmpty() ? "基础技术能力" : String.join("、", matched))
                        + " 相关经验，建议突出与岗位目标直接相关的项目成果。",
                highlights,
                suggestions,
                "LOCAL_DEMO",
                fallbackRequirements(resumeText, jd, match, evidence),
                evidence
        );
    }

    /**
     * 在 AI 不可用时根据历史回答长度和技能关键词生成问题。
     *
     * @param request 当前面试上下文
     * @return 来源标记为 LOCAL_DEMO 的面试题
     */
    private InterviewQuestion fallbackQuestion(InterviewQuestionRequest request) {
        List<InterviewTurnContext> history = safeHistory(request.history());
        if (!history.isEmpty()) {
            InterviewTurnContext last = history.get(history.size() - 1);
            if (last.answer() == null || last.answer().length() < 80) {
                return new InterviewQuestion("刚才的回答比较概括。请用一个真实项目说明具体场景、你的行动和最终结果。", "项目深挖", "验证候选人的实际参与深度", "LOCAL_DEMO");
            }
            return new InterviewQuestion("在刚才的方案中，你遇到的最大技术权衡是什么？如果重新设计，你会改变哪一点？", "技术决策", "追问方案取舍与复盘能力", "LOCAL_DEMO");
        }
        String focus = detectKnownSkills(request.resumeText()).stream().findFirst().orElse("微服务");
        return new InterviewQuestion("请选一个最能代表你能力的项目，说明你如何使用 " + focus + " 解决核心问题，并给出结果数据。", focus, "从简历项目验证技术真实性与表达结构", "LOCAL_DEMO");
    }

    /**
     * 在 AI 不可用时按照回答长度、技术词和量化信息进行规则评分。
     *
     * @param request 当前面试回答及上下文
     * @return 来源标记为 LOCAL_DEMO 的评价结果
     */
    private InterviewEvaluation fallbackEvaluation(InterviewEvaluationRequest request) {
        String answer = request.answer().trim();
        long effectiveLength = answer.codePoints()
                .filter(Character::isLetterOrDigit)
                .count();
        if (effectiveLength < 10) {
            return new InterviewEvaluation(
                    0,
                    "回答内容无效，无法体现对问题的理解和实际项目经验。",
                    List.of(),
                    List.of("请至少使用 10 个有效文字，说明具体场景、个人行动和结果"),
                    "请重新组织回答后再继续",
                    "LOCAL_DEMO"
            );
        }
        int score = 20;
        score += Math.min(20, answer.length() / 15);
        if (containsAny(answer, "背景", "目标", "负责", "行动", "结果")) {
            score += 12;
        }
        if (answer.matches(".*\\d+.*")) {
            score += 10;
        }
        long skillHits = detectKnownSkills(answer).size();
        score += (int) Math.min(10, skillHits * 3);
        score = Math.min(95, score);
        List<String> strengths = new ArrayList<>();
        if (answer.length() >= 100) {
            strengths.add("回答信息量较充分");
        }
        if (answer.matches(".*\\d+.*")) {
            strengths.add("包含量化或数据证据");
        }
        if (skillHits > 0) {
            strengths.add("能够结合技术点说明方案");
        }
        List<String> improvements = new ArrayList<>();
        if (answer.length() < 100) {
            improvements.add("补充具体项目场景和个人职责");
        }
        if (!answer.matches(".*\\d+.*")) {
            improvements.add("补充性能、效率、规模等量化结果");
        }
        improvements.add("说明方案取舍、风险与复盘，而不只描述做了什么");
        return new InterviewEvaluation(
                score,
                strengths.isEmpty()
                        ? "回答信息不足，暂时无法确认技术能力和个人贡献。"
                        : "回答包含部分有效信息；建议进一步用 STAR 结构证明个人贡献和结果。",
                strengths,
                improvements,
                "继续追问项目难点、技术权衡和结果真实性",
                "LOCAL_DEMO"
        );
    }

    /**
     * 从文本中识别系统内置的常见技术关键词。
     *
     * @param text 待检测文本
     * @return 按内置词表顺序排列的命中技能
     */
    private List<String> detectKnownSkills(String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return KNOWN_SKILLS.stream().filter(skill -> containsSkill(lower, skill)).toList();
    }

    /**
     * 使用字母数字边界匹配英文技术名，避免 JavaScript 误命中 Java、MongoDB 误命中 Go。
     */
    private boolean containsSkill(String normalizedText, String skill) {
        return FaithfulnessChecker.containsTerm(normalizedText, skill);
    }

    /**
     * 模型生成的概述与亮点中，数字和技术词必须能在简历原文中找到；只记录日志与指标，不修改返回结果。
     */
    private void recordUnsupportedClaims(String useCase, String resumeText, String summary, List<String> highlights) {
        List<String> claims = new ArrayList<>();
        if (summary != null && !summary.isBlank()) claims.add(summary);
        claims.addAll(safeList(highlights));
        FaithfulnessChecker.Report report = FaithfulnessChecker.check(resumeText, claims, KNOWN_SKILLS);
        if (report.supported()) return;
        log.warn("AI 输出含简历里找不到依据的内容：event=unsupported_claims useCase={} claims={} unsupportedClaims={} numbers={} terms={}",
                useCase, report.claims(), report.findings().size(), report.unsupportedNumbers(), report.unsupportedTerms());
        if (metrics != null) {
            if (report.unsupportedNumbers() > 0) metrics.unsupportedClaims(useCase, "number", report.unsupportedNumbers());
            if (report.unsupportedTerms() > 0) metrics.unsupportedClaims(useCase, "technology", report.unsupportedTerms());
        }
    }

    /**
     * 提取长度足够且非空的文本行，供本地规则分析使用。
     *
     * @param text 原始多行文本
     * @return 最多三十条有效文本行
     */
    private List<String> meaningfulLines(String text) {
        if (text == null) {
            return List.of();
        }
        return Arrays.stream(text.split("[\\r\\n]+"))
                .map(String::trim)
                .filter(line -> line.length() >= 8)
                .limit(30)
                .toList();
    }

    /**
     * 判断文本是否包含任意一个目标关键词。
     *
     * @param text 待检测文本
     * @param words 目标关键词
     * @return 至少命中一个关键词时返回 {@code true}
     */
    private boolean containsAny(String text, String... words) {
        return Arrays.stream(words).anyMatch(text::contains);
    }

    /**
     * 清理面试历史中的空元素，并限制最大轮数。
     *
     * @param history 原始历史问答
     * @return 最多二十轮的安全列表
     */
    private List<InterviewTurnContext> safeHistory(List<InterviewTurnContext> history) {
        if (history == null) {
            return List.of();
        }
        return history.stream()
                .filter(Objects::nonNull)
                .limit(20)
                .toList();
    }

    /** 只保留最近三轮，优先把当前问题和回答留在模型输入预算内。 */
    private List<InterviewTurnContext> recentHistory(List<InterviewTurnContext> history) {
        List<InterviewTurnContext> safe = safeHistory(history);
        int fromIndex = Math.max(0, safe.size() - 3);
        return safe.subList(fromIndex, safe.size());
    }

    /**
     * 将面试历史序列化为 Prompt 使用的 JSON。
     *
     * @param value 待序列化对象
     * @return JSON 文本；序列化失败时返回空数组
     */
    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception exception) {
            log.warn("面试历史序列化失败，改用空 JSON 数组", exception);
            return "[]";
        }
    }

    /**
     * 移除模型偶尔附加的 Markdown JSON 代码块标记。
     *
     * @param content 模型原始返回内容
     * @return 可交给 Jackson 解析的 JSON 文本
     */
    private String cleanJson(String content) {
        String value = content.trim();
        if (value.startsWith("```")) {
            value = value.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
        }
        return value;
    }

    /**
     * 限制单段 Prompt 输入长度，避免请求体和模型上下文过大。
     *
     * @param text 原始文本
     * @return 最多包含 12000 个字符的文本
     */
    private String limit(String text) {
        return limit(text, 12_000);
    }

    private String limit(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) return text;
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }
}
