package com.resumeai.rag;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 一次性导入 classpath 下的 Markdown 知识库；完成后关闭 rag.ingest-on-startup。 */
@Component
@ConditionalOnProperty(prefix = "rag", name = "ingest-on-startup", havingValue = "true")
@Slf4j
public class RagKnowledgeIngestionRunner implements CommandLineRunner {
    private final RagService ragService;

    public RagKnowledgeIngestionRunner(RagService ragService) { this.ragService = ragService; }

    @Override
    public void run(String... args) throws Exception {
        Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:rag/knowledge/*.md");
        List<RagDocument> documents = new ArrayList<>();
        for (Resource resource : resources) {
            String source = resource.getFilename() == null ? resource.getDescription() : resource.getFilename();
            String text = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            documents.addAll(chunk(source, text));
        }
        try {
            int indexed = ragService.indexDocuments(documents);
            log.info("event=rag_knowledge_ingested files={} chunks={} indexed={}", resources.length, documents.size(), indexed);
        } catch (Exception exception) {
            // 导入是启动后的辅助任务，不能因为 Qdrant/Ollama 短暂不可用而阻断主应用启动。
            log.error("event=rag_knowledge_ingest_failed files={} chunks={} reason={}",
                    resources.length, documents.size(), exception.getClass().getSimpleName());
        }
    }

    static List<RagDocument> chunk(String source, String text) {
        List<RagDocument> chunks = new ArrayList<>();
        int max = 1200;
        int overlap = 150;
        for (int start = 0; start < text.length();) {
            int end = Math.min(text.length(), start + max);
            chunks.add(new RagDocument(source, text.substring(start, end)));
            if (end == text.length()) break;
            start = end - overlap;
        }
        return chunks;
    }
}
