package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 把整段 JD 这类多主题查询拆成多段分别检索，再把各段结果轮流合并。 */
final class QuerySegments {
    /** 一份 JD 的要求通常不超过 20 行；上限让向量化和检索的开销有界。 */
    static final int MAX_SEGMENTS = 20;
    private static final int MIN_SEGMENT_CODE_POINTS = 6;
    private static final Pattern SEPARATOR = Pattern.compile("[\\n；;。]");

    private QuerySegments() { }

    /** 按换行和句末标点拆段，去掉过短的段和“任职要求：”这类标题行；拆不出有效段时整个查询作为一段。 */
    static List<String> split(String query) {
        Set<String> segments = new LinkedHashSet<>();
        for (String part : SEPARATOR.split(query)) {
            String segment = part.strip();
            boolean heading = segment.endsWith("：") || segment.endsWith(":");
            if (!heading && segment.codePointCount(0, segment.length()) >= MIN_SEGMENT_CODE_POINTS) {
                segments.add(segment);
            }
            if (segments.size() == MAX_SEGMENTS) break;
        }
        return segments.isEmpty() ? List.of(query.strip()) : List.copyOf(segments);
    }

    /**
     * 首段固定排第一（面试评分时首段是题目本身），其余段按各自最高分降序，再每段轮流取一条直到取满。
     * 轮流取保证前几条覆盖不同要求，而不是被同一个主题的多个片段占满。
     */
    static List<RagSearchResult> merge(List<List<RagSearchResult>> perSegment, int limit) {
        List<List<RagSearchResult>> ordered = new ArrayList<>();
        ordered.add(perSegment.get(0));
        perSegment.stream().skip(1)
                .filter(results -> !results.isEmpty())
                .sorted(Comparator.comparingDouble((List<RagSearchResult> results) -> results.get(0).score()).reversed())
                .forEach(ordered::add);
        int rounds = ordered.stream().mapToInt(List::size).max().orElse(0);
        Map<String, RagSearchResult> merged = new LinkedHashMap<>();
        for (int round = 0; round < rounds && merged.size() < limit; round++) {
            for (List<RagSearchResult> results : ordered) {
                if (round < results.size()) {
                    RagSearchResult result = results.get(round);
                    merged.putIfAbsent(result.source() + "\n" + result.content(), result);
                    if (merged.size() == limit) break;
                }
            }
        }
        return List.copyOf(merged.values());
    }
}
