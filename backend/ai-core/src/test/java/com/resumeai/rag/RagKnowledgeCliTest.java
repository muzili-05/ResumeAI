package com.resumeai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class RagKnowledgeCliTest {
    @TempDir Path directory;

    @Test
    void previewGeneratesReviewableCorpusWithoutCallingExternalServices() throws Exception {
        RagService service = mock(RagService.class);
        Path report = directory.resolve("preview.json");
        RagKnowledgeCli.writeReport("preview", report, new RagProperties(), service);
        var json = new ObjectMapper().readTree(report.toFile());
        assertThat(json.path("files").asInt()).isEqualTo(16);
        assertThat(json.path("chunks").asInt()).isGreaterThan(16);
        assertThat(json.path("indexed").asInt()).isZero();
        assertThat(json.path("documents").size()).isEqualTo(json.path("chunks").asInt());
        assertThat(json.at("/documents/0/documentVersion").asText()).hasSize(64);
        verifyNoInteractions(service);
    }

    @Test
    void environmentBindingAndCrossPropertyValidationApplyToStandaloneIngestion() {
        RagProperties properties = RagKnowledgeCli.fromEnvironment(Map.of(
                "RAG_ENABLED", "true", "RAG_QDRANT_URL", "http://127.0.0.1:16333", "RAG_QDRANT_COLLECTION", "test_knowledge",
                "RAG_CHUNK_MAX_CHARS", "300", "RAG_CHUNK_OVERLAP_CHARS", "30"));
        assertThat(properties.isEnabled()).isTrue();
        assertThat(properties.getQdrantUrl()).isEqualTo("http://127.0.0.1:16333");
        assertThat(properties.getCollection()).isEqualTo("test_knowledge");
        assertThat(properties.getChunkMaxChars()).isEqualTo(300);
        assertThatThrownBy(() -> RagKnowledgeCli.fromEnvironment(Map.of(
                "RAG_CHUNK_MAX_CHARS", "10", "RAG_CHUNK_OVERLAP_CHARS", "10")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chunk-overlap-chars");
    }

    @Test
    void ingestionRequiresExplicitEnableAndDoesNotWriteSuccessReportOnFailure() {
        RagService service = mock(RagService.class);
        Path report = directory.resolve("ingest.json");
        assertThatThrownBy(() -> RagKnowledgeCli.writeReport("ingest", report, new RagProperties(), service))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(service);
        var properties = new RagProperties();
        properties.setEnabled(true);
        when(service.indexDocuments(anyList())).thenThrow(new IllegalStateException("unavailable"));
        assertThatThrownBy(() -> RagKnowledgeCli.writeReport("ingest", report, properties, service))
                .isInstanceOf(IllegalStateException.class).hasMessage("unavailable");
        assertThat(report).doesNotExist();
    }
}
