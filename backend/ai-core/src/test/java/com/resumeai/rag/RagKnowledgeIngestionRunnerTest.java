package com.resumeai.rag;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RagKnowledgeIngestionRunnerTest {
    @Test
    void chunksLongDocumentWithOverlapAndRetainsAllBoundaries() {
        String text = "a".repeat(2_000);
        var chunks = RagKnowledgeIngestionRunner.chunk("test.md", text);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).hasSize(1_200);
        assertThat(chunks.get(1).content()).hasSize(950);
        assertThat(chunks.get(1).content()).startsWith("a");
        assertThat(chunks).allMatch(chunk -> chunk.documentVersion().length() == 64);
    }

    @Test
    void keepsMarkdownSectionMetadata() {
        var chunks = RagKnowledgeIngestionRunner.chunk(
                "java.md",
                "# Java\nJava 基础\n\n## Spring\nSpring Boot 配置"
        );

        assertThat(chunks).extracting(RagDocument::section)
                .containsExactly("Java", "Java > Spring");
        assertThat(chunks).extracting(RagDocument::chunkIndex)
                .containsExactly(0, 1);
    }

    @Test
    void skipsIngestionWhenRagIsDisabled() throws Exception {
        RagService service = mock(RagService.class);
        new RagKnowledgeIngestionRunner(service, new RagProperties()).run();
        verifyNoInteractions(service);
    }

    @Test
    void propagatesIndexFailureInsteadOfReportingSuccess() {
        RagService service = mock(RagService.class);
        RagProperties properties = enabledProperties();
        when(service.indexDocuments(anyList())).thenThrow(new IllegalStateException("Qdrant unavailable"));

        assertThatThrownBy(() -> new RagKnowledgeIngestionRunner(service, properties).run())
                .isInstanceOf(IllegalStateException.class).hasMessage("Qdrant unavailable");
    }

    @Test
    void rejectsIncompleteIndexCount() {
        RagService service = mock(RagService.class);
        when(service.indexDocuments(anyList())).thenReturn(0);

        assertThatThrownBy(() -> new RagKnowledgeIngestionRunner(service, enabledProperties()).run())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("indexed 0 of");
    }

    @Test
    void passesConfiguredChunksToIndexOnce() throws Exception {
        RagService service = mock(RagService.class);
        RagProperties properties = enabledProperties();
        properties.setChunkMaxChars(100);
        properties.setChunkOverlapChars(10);
        var expected = RagKnowledgeIngestionRunner.loadDocuments(properties);
        when(service.indexDocuments(expected)).thenReturn(expected.size());

        new RagKnowledgeIngestionRunner(service, properties).run();

        verify(service).indexDocuments(expected);
        assertThat(expected).allSatisfy(chunk -> assertThat(chunk.content()
                .codePointCount(0, chunk.content().length())).isLessThanOrEqualTo(100));
    }

    @Test
    void loadsResourcesInStableSourceOrderWithoutMutatingInput() throws Exception {
        Resource first = resource("z.md", "# Z\n最后");
        Resource second = resource("a.md", "# A\n最先");
        Resource[] resources = {first, second};

        var documents = RagKnowledgeIngestionRunner.loadDocuments(new RagProperties(), resources);

        assertThat(documents).extracting(RagDocument::source).containsExactly("a.md", "z.md");
        assertThat(resources).containsExactly(first, second);
    }

    @Test
    void refusesEmptyAndDuplicateSourcesSoStaleVersionsAreNotSilentlyRetained() {
        RagProperties properties = new RagProperties();
        assertThatThrownBy(() -> RagKnowledgeIngestionRunner.loadDocuments(properties, new Resource[0]))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("No Markdown");
        assertThatThrownBy(() -> RagKnowledgeIngestionRunner.loadDocuments(properties,
                new Resource[]{resource("empty.md", "# 只有标题\n\n")}))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no body");
        assertThatThrownBy(() -> RagKnowledgeIngestionRunner.loadDocuments(properties,
                new Resource[]{resource("same.md", "一个版本"), resource("same.md", "另一个版本")}))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Duplicate");
    }

    private static RagProperties enabledProperties() {
        RagProperties properties = new RagProperties();
        properties.setEnabled(true);
        return properties;
    }

    private static Resource resource(String name, String content) {
        return new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8), name) {
            @Override
            public String getFilename() { return name; }
        };
    }
}
