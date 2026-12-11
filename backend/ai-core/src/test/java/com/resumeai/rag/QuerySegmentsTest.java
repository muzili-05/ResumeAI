package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class QuerySegmentsTest {

    @Test
    void splitsJobDescriptionIntoRequirementLinesAndDropsHeadingsShortAndDuplicateLines() {
        String jd = """
                Java 后端开发工程师
                任职要求：
                1. 熟悉 Spring Boot；理解事务机制
                2. 熟悉 MySQL 索引。
                好
                2. 熟悉 MySQL 索引
                """;

        assertThat(QuerySegments.split(jd)).containsExactly(
                "Java 后端开发工程师", "1. 熟悉 Spring Boot", "理解事务机制", "2. 熟悉 MySQL 索引");
    }

    @Test
    void keepsWholeQueryWhenNoSegmentIsLongEnoughAndCapsSegmentCount() {
        assertThat(QuerySegments.split("  Java  ")).containsExactly("Java");

        String manyLines = IntStream.range(0, 30).mapToObj(i -> "第 " + i + " 条技术要求").collect(Collectors.joining("\n"));
        List<String> segments = QuerySegments.split(manyLines);
        assertThat(segments).hasSize(QuerySegments.MAX_SEGMENTS);
        assertThat(segments.get(0)).isEqualTo("第 0 条技术要求");
    }

    @Test
    void mergeKeepsFirstSegmentFirstOrdersOthersByTopScoreAndTakesTurns() {
        List<RagSearchResult> question = List.of(hit("q1", 0.55, "题目相关"), hit("q2", 0.53, "题目次相关"));
        List<RagSearchResult> weak = List.of(hit("w1", 0.60, "弱相关"));
        List<RagSearchResult> strong = List.of(hit("s1", 0.80, "强相关"), hit("s2", 0.70, "强相关二"));

        assertThat(QuerySegments.merge(List.of(question, weak, List.of(), strong), 4))
                .extracting(RagSearchResult::id).containsExactly("q1", "s1", "w1", "q2");
    }

    @Test
    void mergeSkipsDuplicatesAcrossSegmentsAndToleratesEmptyFirstSegment() {
        List<RagSearchResult> first = List.of();
        List<RagSearchResult> second = List.of(hit("a", 0.9, "同一片段"), hit("b", 0.8, "另一片段"));
        List<RagSearchResult> third = List.of(hit("a-copy", 0.7, "同一片段"));

        assertThat(QuerySegments.merge(List.of(first, second, third), 5))
                .extracting(RagSearchResult::id).containsExactly("a", "b");
    }

    private static RagSearchResult hit(String id, double score, String content) {
        return new RagSearchResult(id, score, content, "kb.md", "");
    }
}
