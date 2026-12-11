package com.resumeai.rag;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarkdownKnowledgeChunkerTest {
    @Test
    void retainsNestedHeadingPathAndResetsSiblings() {
        var chunks = chunk("序言\n# Java ###\n基础\n## Spring\n框架\n### 事务\n原子性\n"
                + "## JVM\n内存\n# Redis\n缓存");

        assertThat(chunks).extracting(RagDocument::section)
                .containsExactly("", "Java", "Java > Spring", "Java > Spring > 事务", "Java > JVM", "Redis");
        assertThat(chunks).extracting(RagDocument::content)
                .containsExactly("序言", "基础", "框架", "原子性", "内存", "缓存");
        assertThat(chunks).extracting(RagDocument::chunkIndex).containsExactly(0, 1, 2, 3, 4, 5);
    }

    @Test
    void dropsLinkOnlyListLinesAndSectionsThatContainNothingElse() {
        var chunks = chunk("# 文档\n## Redis\n缓存回源要限流，参见 [官方文档](https://redis.io)。\n"
                + "## 参考来源\n- [Redis 持久化](https://redis.io/persistence)\n* [SET 命令](https://redis.io/set)\n"
                + "## 项目约定\n本篇是项目约定。\n\n- [规则代码](../Rules.java)\n");

        assertThat(chunks).extracting(RagDocument::section).containsExactly("文档 > Redis", "文档 > 项目约定");
        assertThat(chunks).extracting(RagDocument::content)
                .containsExactly("缓存回源要限流，参见 [官方文档](https://redis.io)。", "本篇是项目约定。");
    }

    @Test
    void preservesHashesInsideBacktickAndTildeFences() {
        String code = "````markdown\n# 代码标题\n```\n## 仍在四反引号围栏\n````\n"
                + "~~~text\n# 波浪线围栏\n~~~";
        var chunks = chunk("# 文档\n" + code + "\n## 正常标题\n正常正文");

        assertThat(chunks).extracting(RagDocument::section).containsExactly("文档", "文档 > 正常标题");
        assertThat(chunks.get(0).content()).isEqualTo(code);
    }

    @Test
    void keepsAnUnclosedFenceAsBodyAndDoesNotTreatIndentedHashesAsHeading() {
        var chunks = chunk("# 文档\n    # 缩进代码\n前言\n```shell\n# 注释\n## 仍在代码内");
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).section()).isEqualTo("文档");
        assertThat(chunks.get(0).content()).contains("# 缩进代码", "# 注释", "## 仍在代码内");
    }

    @Test
    void normalizesBomAndLineEndingsBeforeChunkingAndVersioning() {
        String normalized = "# Java\n基础\n\n## Spring\n事务。";
        var expected = chunk(normalized);

        assertThat(chunk("\uFEFF" + normalized.replace("\n", "\r\n"))).isEqualTo(expected);
        assertThat(chunk(normalized.replace('\n', '\r'))).isEqualTo(expected);
    }

    @Test
    void versionsIncludeTheAlgorithmAndChunkConfiguration() throws Exception {
        String text = "同一份正文";
        var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, 20, 2);
        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((MarkdownKnowledgeChunker.ALGORITHM_VERSION + "\nchunk=20:2\n" + text)
                        .getBytes(StandardCharsets.UTF_8)));

        assertThat(chunks.get(0).documentVersion()).isEqualTo(expected).hasSize(64);
        assertThat(MarkdownKnowledgeChunker.chunk("test.md", text, 20, 3).get(0).documentVersion())
                .isNotEqualTo(expected);
        assertThat(MarkdownKnowledgeChunker.chunk("test.md", text + "变更", 20, 2).get(0).documentVersion())
                .isNotEqualTo(expected);
    }

    @Test
    void choosesParagraphBoundaryBeforeSentenceBoundaryWithinUsefulWindow() {
        String paragraph = "甲".repeat(10) + "\n\n";
        String text = paragraph + "乙".repeat(4) + "。" + "丙".repeat(12);
        var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, 20, 2);

        assertThat(chunks.get(0).content()).isEqualTo(paragraph);
        assertThat(rebuild(chunks, 2)).isEqualTo(text);
    }

    @Test
    void choosesChineseSentenceBoundaryAndPreservesExactOverlap() {
        String sentence = "甲".repeat(11) + "。";
        String text = sentence + "乙".repeat(17);
        var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, 20, 3);

        assertThat(chunks.get(0).content()).isEqualTo(sentence);
        assertThat(chunks.get(1).content()).startsWith("甲甲。");
        assertThat(rebuild(chunks, 3)).isEqualTo(text);
    }

    @Test
    void doesNotCreateTinyChunksAtEarlyWhitespaceOrSentence() {
        String text = "短。 " + "甲".repeat(55);
        var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, 20, 4);

        assertThat(chunks.get(0).content()).hasSize(20);
        assertThat(rebuild(chunks, 4)).isEqualTo(text);
        assertThat(chunks).allMatch(chunk -> !chunk.content().isBlank());
    }

    @Test
    void makesProgressWithLargeOverlapWithoutLosingBody() {
        String text = "甲甲。乙乙。丙丙。丁丁。戊戊。";
        var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, 6, 5);

        assertThat(chunks).hasSize(text.length() - 5);
        assertThat(rebuild(chunks, 5)).isEqualTo(text);
    }

    @Test
    void keepsSupplementaryCharactersWholeAtSplitAndOverlapBoundaries() {
        String text = "甲😀乙🧑丙🚀丁🎯戊";
        for (int max = 1; max <= 5; max++) {
            for (int overlap = 0; overlap < max; overlap++) {
                var chunks = MarkdownKnowledgeChunker.chunk("test.md", text, max, overlap);
                assertThat(rebuild(chunks, overlap)).isEqualTo(text);
                int limit = max;
                assertThat(chunks).allSatisfy(chunk -> {
                    String body = chunk.content();
                    assertThat(body.codePointCount(0, body.length())).isLessThanOrEqualTo(limit);
                    assertThat(Character.isLowSurrogate(body.charAt(0))).isFalse();
                    assertThat(Character.isHighSurrogate(body.charAt(body.length() - 1))).isFalse();
                });
            }
        }
    }

    @Test
    void returnsNoChunksForBlankOrHeadingOnlyInput() {
        assertThat(chunk(null)).isEmpty();
        assertThat(chunk(" \n\n\t")).isEmpty();
        assertThat(chunk("# 根标题\n## 空章节\n")).isEmpty();
    }

    @Test
    void rejectsInvalidConfigurationEvenForEmptyInput() {
        int[][] invalid = {{0, 0}, {-1, 0}, {10, -1}, {10, 10}, {10, 11}};
        for (int[] config : invalid) {
            assertThatThrownBy(() -> MarkdownKnowledgeChunker.chunk("test.md", "", config[0], config[1]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static List<RagDocument> chunk(String text) {
        return MarkdownKnowledgeChunker.chunk("test.md", text, 1200, 150);
    }

    private static String rebuild(List<RagDocument> chunks, int overlap) {
        StringBuilder result = new StringBuilder(chunks.get(0).content());
        for (int index = 1; index < chunks.size(); index++) {
            String content = chunks.get(index).content();
            result.append(content.substring(content.offsetByCodePoints(0, overlap)));
        }
        return result.toString();
    }
}
