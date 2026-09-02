package com.resumeai.rag;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RagKnowledgeIngestionRunnerTest {
    @Test
    void chunksLongDocumentWithOverlapAndRetainsAllBoundaries() {
        String text = "a".repeat(2_000);
        var chunks = RagKnowledgeIngestionRunner.chunk("test.md", text);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).hasSize(1_200);
        assertThat(chunks.get(1).content()).hasSize(950);
        assertThat(chunks.get(1).content()).startsWith("a");
    }
}
