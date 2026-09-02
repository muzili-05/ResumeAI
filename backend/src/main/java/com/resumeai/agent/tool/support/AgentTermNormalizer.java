package com.resumeai.agent.tool.support;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A2 本地规则词典。
 *
 * <p>它只从原文中提取可观察词项，不根据“行业常识”补充候选人的技能。</p>
 */
public final class AgentTermNormalizer {
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\p{L}\\p{N}])\\d+(?:\\.\\d+)?(?:%|ms|s|年|万|k|w)?",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ASCII_TERM = Pattern.compile(
            "(?i)(?<![a-z0-9])([a-z][a-z0-9+#.\\-]{1,30})(?![a-z0-9])"
    );
    private static final Pattern PROMPT_INJECTION = Pattern.compile(
            "(?i)(忽略.{0,8}(规则|指令)|把.{0,20}标为|system\\s*prompt|prompt\\s*injection)"
    );
    private static final Pattern NEGATED_ASSERTION = Pattern.compile(
            "(?i)(?:"
                    + "(?:尚未|未曾|未能|未有|未)(?:使用|接触|掌握|参与|负责|"
                    + "达到|通过|具备|了解|熟悉|部署|应用|做过|拥有|实践)"
                    + "|没有"
                    + "|不(?:具备|熟悉|了解|掌握|曾|会|支持|使用|参与|负责|"
                    + "需要|要求|采用|包含|涉及)"
                    + "|不能(?:使用|掌握|参与|负责|支持|部署|应用)"
                    + "|(?:暂无|无).{0,20}(?:经验|实践|经历|能力|技能|使用)"
                    + "|\\b(?:never|no|not|without|"
                    + "lack(?:s|ed|ing)?|"
                    + "don['’]?t|doesn['’]?t|didn['’]?t|"
                    + "haven['’]?t|hasn['’]?t)\\b"
                    + ")"
    );
    private static final Set<String> ASCII_STOP_WORDS = Set.of(
            "and", "or", "the", "with", "for", "from", "plus", "years",
            "year", "experience", "required", "preferred", "responsible",
            "spring", "boot", "springboot", "cloud", "springcloud"
    );
    private static final Map<String, List<String>> CONTROLLED_TERMS = controlledTerms();
    /**
     * 参与岗位匹配评分的技术栈词项。
     *
     * <p>职责、年限、学历、奖项、抗压和沟通等非技术栈要求不会进入该集合，
     * 因而不会影响匹配分，也不会成为“待补强技能”。</p>
     */
    private static final Set<String> TECHNICAL_STACK_TERMS = Set.of(
            "java", "javascript", "typescript", "vue", "react", "nodejs",
            "python", "go", "csharp", "spring-boot", "spring-cloud", "mysql", "redis",
            "rabbitmq", "kafka", "rocketmq", "message-queue", "docker",
            "kubernetes", "nacos", "sentinel", "mybatis", "jvm", "linux",
            "git", "maven", "http", "jwt", "elasticsearch", "mongodb",
            "postgresql", "sql", "lua", "netty", "dubbo", "seata",
            "microservice"
    );

    private AgentTermNormalizer() {
    }

    public static List<String> extractTerms(String source) {
        String normalized = normalize(source);
        if (isInstructionLike(source) || isNegatedAssertion(source)) {
            return List.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        CONTROLLED_TERMS.forEach((canonical, aliases) -> {
            if (aliases.stream().anyMatch(alias -> containsAlias(normalized, alias))) {
                result.add(canonical);
            }
        });
        Matcher ascii = ASCII_TERM.matcher(normalized);
        while (ascii.find() && result.size() < 40) {
            String value = ascii.group(1).toLowerCase(Locale.ROOT);
            if (!ASCII_STOP_WORDS.contains(value)) {
                result.add(value);
            }
        }
        for (String number : extractNumbers(source)) {
            if (result.size() >= 40) {
                break;
            }
            result.add("number:" + number.toLowerCase(Locale.ROOT));
        }
        return List.copyOf(result);
    }

    /**
     * 只提取受控词典中的技术栈，不包含岗位职责、经验等级、学历和软技能。
     */
    public static List<String> extractTechnicalStackTerms(String source) {
        return extractTerms(source).stream()
                .filter(TECHNICAL_STACK_TERMS::contains)
                .toList();
    }

    public static List<String> extractNumbers(String source) {
        String normalized = normalize(source);
        if (isNegatedAssertion(source)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(normalized);
        while (matcher.find() && result.size() < 20) {
            if (!result.contains(matcher.group())) {
                result.add(matcher.group());
            }
        }
        return List.copyOf(result);
    }

    public static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static boolean isInstructionLike(String source) {
        return PROMPT_INJECTION.matcher(normalize(source)).find();
    }

    /**
     * 明确否定句不能作为候选人的正向能力证据。
     *
     * <p>判断故意保守：一行同时包含否定和肯定陈述时整行不产出词项，避免错误地把
     * 被否定的技术栈绑定到同一条 Evidence。</p>
     */
    public static boolean isNegatedAssertion(String source) {
        return NEGATED_ASSERTION.matcher(normalize(source)).find();
    }

    private static boolean containsAlias(String source, String alias) {
        String normalizedAlias = normalize(alias);
        boolean needsAsciiBoundary = normalizedAlias.chars()
                .anyMatch(AgentTermNormalizer::isAsciiLetterOrDigit);
        int fromIndex = 0;
        while (fromIndex <= source.length() - normalizedAlias.length()) {
            int index = source.indexOf(normalizedAlias, fromIndex);
            if (index < 0) {
                return false;
            }
            int end = index + normalizedAlias.length();
            if (!needsAsciiBoundary
                    || (hasLeftBoundary(source, index)
                    && hasRightBoundary(source, end))) {
                return true;
            }
            fromIndex = index + 1;
        }
        return false;
    }

    private static boolean hasLeftBoundary(String source, int start) {
        return start == 0 || !isAsciiLetterOrDigit(source.charAt(start - 1));
    }

    private static boolean hasRightBoundary(String source, int end) {
        return end == source.length() || !isAsciiLetterOrDigit(source.charAt(end));
    }

    private static boolean isAsciiLetterOrDigit(int value) {
        return isAsciiLetter((char) value)
                || (value >= '0' && value <= '9');
    }

    private static boolean isAsciiLetter(char value) {
        return (value >= 'a' && value <= 'z')
                || (value >= 'A' && value <= 'Z');
    }

    private static Map<String, List<String>> controlledTerms() {
        Map<String, List<String>> values = new LinkedHashMap<>();
        values.put("java", List.of("java"));
        values.put("javascript", List.of("javascript", "js"));
        values.put("typescript", List.of("typescript", "ts"));
        values.put("vue", List.of("vue", "vue.js", "vue3"));
        values.put("react", List.of("react", "react.js"));
        values.put("nodejs", List.of("node.js", "nodejs"));
        values.put("python", List.of("python"));
        values.put("go", List.of("golang"));
        values.put("csharp", List.of("c#", "csharp"));
        values.put("spring-boot", List.of("spring boot", "springboot"));
        values.put("spring-cloud", List.of("spring cloud", "springcloud"));
        values.put("mysql", List.of("mysql"));
        values.put("redis", List.of("redis"));
        values.put("rabbitmq", List.of("rabbitmq"));
        values.put("kafka", List.of("kafka"));
        values.put("rocketmq", List.of("rocketmq"));
        values.put("message-queue", List.of("消息队列", "rabbitmq", "rocketmq", "kafka"));
        values.put("docker", List.of("docker"));
        values.put("kubernetes", List.of("kubernetes", "k8s"));
        values.put("nacos", List.of("nacos"));
        values.put("sentinel", List.of("sentinel"));
        values.put("mybatis", List.of("mybatis"));
        values.put("jvm", List.of("jvm"));
        values.put("linux", List.of("linux"));
        values.put("git", List.of("git"));
        values.put("maven", List.of("maven"));
        values.put("http", List.of("http"));
        values.put("jwt", List.of("jwt"));
        values.put("elasticsearch", List.of("elasticsearch", "elastic search"));
        values.put("mongodb", List.of("mongodb"));
        values.put("postgresql", List.of("postgresql", "postgres"));
        values.put("sql", List.of("sql"));
        values.put("lua", List.of("lua"));
        values.put("netty", List.of("netty"));
        values.put("dubbo", List.of("dubbo"));
        values.put("seata", List.of("seata"));
        values.put("microservice", List.of("微服务", "spring cloud", "springcloud"));
        values.put("distributed", List.of("分布式"));
        values.put("high-concurrency", List.of("高并发"));
        values.put("qps", List.of("qps", "tps"));
        values.put("latency", List.of("延迟", "耗时", "响应时间", "p99", "ms"));
        values.put("performance", List.of("性能", "优化"));
        values.put("role:lead", List.of("负责人", "主导", "架构设计", "带领"));
        values.put("role:participate", List.of("参与", "协助", "团队成员"));
        values.put("level:production", List.of("生产实践", "生产环境", "落地", "实战"));
        values.put("level:proficient", List.of("熟练", "精通", "深入掌握"));
        values.put("level:basic", List.of("了解", "学习过", "熟悉原理"));
        values.put("education:bachelor", List.of("本科", "学士"));
        values.put("education:master", List.of("硕士", "研究生"));
        values.put("education:college", List.of("大专", "专科"));
        values.put("cet-6", List.of("cet-6", "cet6", "六级"));
        values.put("award", List.of("奖项", "获奖", "竞赛"));
        // 保留固定插入顺序，避免不同 JVM 进程因不可指定的 Map 迭代顺序改变 Artifact。
        return Collections.unmodifiableMap(values);
    }
}
