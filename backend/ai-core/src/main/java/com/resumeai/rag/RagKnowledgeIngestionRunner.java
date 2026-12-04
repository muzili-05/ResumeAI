package com.resumeai.rag;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 一次性导入 classpath 下的 Markdown 知识库；完成后关闭 rag.ingest-on-startup。 */
@Component
@ConditionalOnProperty(prefix = "rag", name = "ingest-on-startup", havingValue = "true")
@Slf4j
public class RagKnowledgeIngestionRunner implements CommandLineRunner {
    private final RagService ragService;
    private final RagProperties properties;

    public RagKnowledgeIngestionRunner(RagService ragService) {
        this(ragService, new RagProperties());
    }

    @Autowired
    public RagKnowledgeIngestionRunner(RagService ragService, RagProperties properties) {
        this.ragService = ragService;
        this.properties = properties;
    }

    @Override
    public void run(String... args) throws Exception {
        if (!properties.isEnabled()) {
            log.info("RAG 未启用，跳过知识库导入：event=rag_knowledge_ingest_skipped reason=rag_disabled");
            return;
        }
        List<RagDocument> documents = List.of();
        try {
            documents = loadDocuments(properties);
            int indexed = ragService.indexDocuments(documents);
            if (indexed != documents.size()) {
                throw new IllegalStateException("Knowledge ingestion indexed " + indexed
                        + " of " + documents.size() + " chunks");
            }
            long files = documents.stream().map(RagDocument::source).distinct().count();
            log.info("知识库导入完成：event=rag_knowledge_ingested files={} chunks={} indexed={}", files, documents.size(), indexed);
        } catch (Exception exception) {
            log.error("知识库导入失败：event=rag_knowledge_ingest_failed chunks={} reason={}",
                    documents.size(), exception.getClass().getSimpleName());
            // 显式启用的一次性导入必须让调用方识别失败，避免误以为新版本已生效。
            throw exception;
        }
    }

    static List<RagDocument> loadDocuments(RagProperties properties) throws IOException {
        Resource[] resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:rag/knowledge/*.md");
        return loadDocuments(properties, resources);
    }

    static List<RagDocument> loadDocuments(RagProperties properties, Resource[] resources) throws IOException {
        if (resources.length == 0) {
            throw new IllegalStateException("No Markdown knowledge resources found");
        }
        Resource[] sorted = resources.clone();
        Arrays.sort(sorted, Comparator.comparing(RagKnowledgeIngestionRunner::source)
                .thenComparing(Resource::getDescription));
        List<RagDocument> documents = new ArrayList<>();
        Set<String> sources = new HashSet<>();
        for (Resource resource : sorted) {
            String source = source(resource);
            if (!sources.add(source)) {
                throw new IllegalStateException("Duplicate Markdown knowledge source: " + source);
            }
            String text;
            try (var inputStream = resource.getInputStream()) {
                text = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            }
            List<RagDocument> chunks = chunk(source, text,
                    properties.getChunkMaxChars(), properties.getChunkOverlapChars());
            if (chunks.isEmpty()) {
                throw new IllegalStateException("Markdown knowledge source has no body: " + source);
            }
            documents.addAll(chunks);
        }
        return List.copyOf(documents);
    }

    private static String source(Resource resource) {
        return resource.getFilename() == null ? resource.getDescription() : resource.getFilename();
    }

    static List<RagDocument> chunk(String source, String text) {
        return chunk(source, text, 1200, 150);
    }

    static List<RagDocument> chunk(String source, String text, int maxChars, int overlapChars) {
        return MarkdownKnowledgeChunker.chunk(source, text, maxChars, overlapChars);
    }
}
