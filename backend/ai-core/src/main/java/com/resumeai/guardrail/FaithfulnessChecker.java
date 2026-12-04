package com.resumeai.guardrail;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 生成文案的规则化事实溯源：每条声明中的数字与已知技术词必须能在原文中找到。
 *
 * <p>覆盖两类最常见的不实生成——放大指标（原文 800ms→200ms，生成 50ms）与凭空出现的技术（原文无 Kafka）。
 * 角色夸大（"参与"写成"主导"）与虚构结果无法用规则识别，需要裁判模型评测补充。</p>
 */
public final class FaithfulnessChecker {
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern THOUSANDS_SEPARATOR = Pattern.compile("(?<=\\d),(?=\\d{3}(?!\\d))");
    private static final Map<String, List<String>> TERM_ABBREVIATIONS = Map.of(
            "kubernetes", List.of("k8s"),
            "elasticsearch", List.of("es")
    );

    private FaithfulnessChecker() {
    }

    /** 单条声明中无法溯源的数字与技术词。 */
    public record Finding(int claimIndex, List<String> unsupportedNumbers, List<String> unsupportedTerms) {
    }

    /** 检查结果；只含索引、数字与技术词，不含声明原文。 */
    public record Report(int claims, List<Finding> findings) {
        public boolean supported() {
            return findings.isEmpty();
        }

        public int unsupportedNumbers() {
            return findings.stream().mapToInt(finding -> finding.unsupportedNumbers().size()).sum();
        }

        public int unsupportedTerms() {
            return findings.stream().mapToInt(finding -> finding.unsupportedTerms().size()).sum();
        }
    }

    public static Report check(String source, List<String> claims, Collection<String> knownTerms) {
        if (claims == null || claims.isEmpty()) return new Report(0, List.of());
        String normalizedSource = normalize(source);
        Set<String> sourceNumbers = numbers(normalizedSource);
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < claims.size(); i++) {
            String claim = normalize(claims.get(i));
            List<String> numbers = numbers(claim).stream().filter(number -> !sourceNumbers.contains(number)).toList();
            List<String> terms = knownTerms.stream()
                    .filter(term -> containsTerm(claim, term) && !containsTerm(normalizedSource, term))
                    .toList();
            if (!numbers.isEmpty() || !terms.isEmpty()) findings.add(new Finding(i, numbers, terms));
        }
        return new Report(claims.size(), List.copyOf(findings));
    }

    /**
     * 在已转为小写的文本中查找技术词：中文词按子串匹配；英文词要求前面不是字母或数字、后面不是字母，避免 "Go" 命中 "Google"。
     * 边界只看英文字母和数字：汉字也属于 \p{L}，按 \p{L} 判断时“使用Redis缓存”这类不留空格的写法一个词都匹配不上。
     * 全称后面允许紧跟版本号（mysql8、junit5、vue3）；缩写不允许，否则 es6 会被当成 Elasticsearch。
     */
    public static boolean containsTerm(String normalizedText, String term) {
        String normalizedTerm = term.toLowerCase(Locale.ROOT);
        if (normalizedTerm.codePoints().anyMatch(codePoint -> Character.UnicodeScript.of(codePoint)
                == Character.UnicodeScript.HAN)) {
            return normalizedText.contains(normalizedTerm);
        }
        List<String> names = List.of(normalizedTerm, normalizedTerm.replaceAll("[\\s.\\-]", ""));
        return names.stream().anyMatch(name -> containsWord(normalizedText, name, "(?![a-z])"))
                || TERM_ABBREVIATIONS.getOrDefault(normalizedTerm, List.of()).stream()
                .anyMatch(abbreviation -> containsWord(normalizedText, abbreviation, "(?![a-z0-9])"));
    }

    /** 按前面不是字母数字、后面满足给定边界的规则查找一个英文词。 */
    private static boolean containsWord(String text, String word, String trailingBoundary) {
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + trailingBoundary).matcher(text).find();
    }

    private static String normalize(String text) {
        if (text == null) return "";
        return THOUSANDS_SEPARATOR.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static Set<String> numbers(String text) {
        Set<String> numbers = new LinkedHashSet<>();
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) numbers.add(matcher.group());
        return numbers;
    }
}
