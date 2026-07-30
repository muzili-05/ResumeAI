package com.resumeai.agent.tool.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceTextSegmenterTest {

    @Test
    void shouldRejectJdInsteadOfSilentlyTruncatingRequirements() {
        assertThatThrownBy(() ->
                SourceTextSegmenter.jdSegments(
                        "要求 Java\n要求 MySQL\n要求 Redis",
                        1_000,
                        2
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("拒绝返回不完整分析");
    }

    @Test
    void shouldRejectResumeInsteadOfSilentlyTruncatingEvidence() {
        assertThatThrownBy(() ->
                SourceTextSegmenter.resumeSegments(
                        "Java\nMySQL\nRedis",
                        1_000,
                        2
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("拒绝返回不完整分析");
    }

    @Test
    void shouldRejectWhenOneLongSegmentNeedsTooManyChunks() {
        assertThatThrownBy(() ->
                SourceTextSegmenter.resumeSegments("123456789", 3, 2)
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("拒绝返回不完整分析");
    }
}
