package com.resumeai.analysis.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.analysis.model.AiModels.InterviewEvaluation;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewQuestion;
import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.model.AiModels.InterviewTurnContext;
import com.resumeai.analysis.model.AiModels.ResumeOptimization;
import com.resumeai.analysis.model.AiModels.ResumeProfile;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.modelgateway.ModelGateway;
import com.resumeai.modelgateway.ModelGatewayRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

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
    private static final List<String> KNOWN_SKILLS = List.of(
            "Java", "Spring Boot", "Spring Cloud", "MySQL", "Redis", "Docker", "Vue",
            "JWT", "MyBatis", "Kafka", "RabbitMQ", "Kubernetes", "微服务", "Linux"
    );

    private final ModelGateway modelGateway;
    private final ObjectMapper objectMapper;

    /**
     * 使用招聘顾问 Prompt 将简历文本解析为结构化资料。
     *
     * @param resumeText 简历纯文本
     * @return 标准化的简历资料；DeepSeek 不可用时返回本地规则结果
     */
    @Override
    public ResumeProfile parseResume(String resumeText) {
        String system = "你是资深技术招聘顾问。只返回 JSON，不要 Markdown。字段必须为 professionalSummary、skills、experiences、education、highlights、source。source 固定为 DEEPSEEK。";
        String user = "请结构化解析下面的简历。不要编造不存在的经历；skills/highlights 等字段必须是字符串数组。\n简历：\n" + limit(resumeText);
        return ask(
                "resume_parse",
                system,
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
        String system = "你是简历优化专家。只返回 JSON。字段为 score(0-100整数)、matchedSkills、missingSkills、optimizedSummary、rewrittenHighlights、suggestions、source。source 固定 DEEPSEEK。建议必须真实，不得虚构候选人经历。";
        String user = "根据 JD 分析并优化简历。\nJD：\n" + limit(jobDescription) + "\n简历：\n" + limit(resumeText);
        return ask("resume_optimize", system, user, ResumeOptimization.class,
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
        String system = "你是严格但友好的 Java 技术面试官。根据简历与 JD 出题，并结合历史回答进行追问。只返回 JSON：question、focusArea、reason、source；source 固定 DEEPSEEK。不要一次问多个问题。";
        String user = "JD：\n" + limit(request.jobDescription()) + "\n简历：\n" + limit(request.resumeText())
                + "\n历史问答：\n" + toJson(safeHistory(request.history()));
        return ask("interview_question", system, user, InterviewQuestion.class, this::normalizeQuestion,
                () -> fallbackQuestion(request));
    }

    /**
     * 根据多个评价维度对当前回答进行评分。
     *
     * @param request 当前问题、回答及面试上下文
     * @return 回答评分和改进建议
     */
    @Override
    public InterviewEvaluation evaluateAnswer(InterviewEvaluationRequest request) {
        String system = "你是技术面试评分官。按准确性、相关性、深度、表达和 STAR 结构评分。只返回 JSON：score、feedback、strengths、improvements、followUpHint、source；score 为 0-100 整数，source 固定 DEEPSEEK。";
        String user = "JD：\n" + limit(request.jobDescription()) + "\n简历：\n" + limit(request.resumeText())
                + "\n问题：" + request.question() + "\n回答：" + request.answer()
                + "\n历史：" + toJson(safeHistory(request.history()));
        return ask("interview_evaluation", system, user, InterviewEvaluation.class, this::normalizeEvaluation,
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
        Optional<String> content = modelGateway.chatJson(new ModelGatewayRequest(useCase, system, user, 1200, 0.35))
                .map(result -> result.content());
        if (content.isPresent()) {
            try {
                return normalizer.apply(readAiResponse(content.get(), type));
            } catch (Exception exception) {
                log.warn("Unable to normalize DeepSeek JSON response; using local fallback", exception);
            }
        }
        log.warn("event=ai_fallback_used responseType={}", type.getSimpleName());
        return fallback.get();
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
        List<String> jdSkills = detectKnownSkills(jobDescription);
        Set<String> resumeSkills = new LinkedHashSet<>(detectKnownSkills(resumeText));
        List<String> deterministicMatched = jdSkills.stream().filter(resumeSkills::contains).toList();
        List<String> deterministicMissing = jdSkills.stream().filter(skill -> !resumeSkills.contains(skill)).toList();
        List<String> matchedSkills = mergeSkillLists(safeList(value.matchedSkills()), deterministicMatched);
        List<String> missingSkills = mergeSkillLists(deterministicMissing, safeList(value.missingSkills()));
        int score = Math.max(clampScore(value.score()), deterministicSkillScore(jdSkills, deterministicMatched));
        return new ResumeOptimization(
                score,
                matchedSkills,
                missingSkills,
                textOrDefault(value.optimizedSummary(), "请突出与目标岗位相关的真实项目经历。"),
                safeList(value.rewrittenHighlights()),
                safeList(value.suggestions()),
                "DEEPSEEK"
        );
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
    private InterviewEvaluation normalizeEvaluation(InterviewEvaluation value) {
        if (value == null) {
            throw new IllegalArgumentException("AI 面试评分结果为空");
        }
        return new InterviewEvaluation(
                clampScore(value.score()),
                textOrDefault(value.feedback(), "回答基本切题，请继续补充项目细节。"),
                safeList(value.strengths()),
                safeList(value.improvements()),
                textOrDefault(value.followUpHint(), "继续追问项目难点和技术取舍"),
                "DEEPSEEK"
        );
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

    /**
     * 根据 JD 技能命中率计算结构化匹配基础分。真实模型可以给更高分，但不能低于字段层面已经
     * 证明的技能匹配下界，避免 score 与 matchedSkills/missingSkills 自相矛盾。
     *
     * @param jdSkills JD 中识别出的技能
     * @param matchedSkills 简历已命中的 JD 技能
     * @return 技能匹配基础分
     */
    private int deterministicSkillScore(List<String> jdSkills, List<String> matchedSkills) {
        return jdSkills.isEmpty() ? 65 : Math.min(96, 45 + matchedSkills.size() * 50 / jdSkills.size());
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
        List<String> jdSkills = detectKnownSkills(jd);
        Set<String> resumeSkills = new LinkedHashSet<>(detectKnownSkills(resumeText));
        List<String> matched = jdSkills.stream().filter(resumeSkills::contains).toList();
        List<String> missing = jdSkills.stream().filter(skill -> !resumeSkills.contains(skill)).toList();
        int score = deterministicSkillScore(jdSkills, matched);
        List<String> suggestions = new ArrayList<>();
        suggestions.add("项目经历按“背景-任务-行动-结果”组织，并补充可验证的量化指标。");
        if (!missing.isEmpty()) {
            suggestions.add("JD 关注但简历证据不足：" + String.join("、", missing) + "；只补充真实掌握的内容。");
        }
        suggestions.add("将与目标岗位最相关的技能和项目放到前两屏，弱化无关经历。");
        List<String> highlights = meaningfulLines(resumeText).stream()
                .filter(line -> containsAny(line, "负责", "开发", "设计", "优化"))
                .limit(4)
                .map(line -> "围绕目标岗位重写：" + line)
                .toList();
        return new ResumeOptimization(
                score,
                matched,
                missing,
                "具备 " + (matched.isEmpty() ? "基础技术能力" : String.join("、", matched))
                        + " 相关经验，建议突出与岗位目标直接相关的项目成果。",
                highlights,
                suggestions,
                "LOCAL_DEMO"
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
        return KNOWN_SKILLS.stream().filter(skill -> lower.contains(skill.toLowerCase(Locale.ROOT))).toList();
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
            log.warn("Unable to serialize interview history; using an empty JSON array", exception);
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
        if (text == null) {
            return "";
        }
        return text.length() <= 12000 ? text : text.substring(0, 12000);
    }
}
