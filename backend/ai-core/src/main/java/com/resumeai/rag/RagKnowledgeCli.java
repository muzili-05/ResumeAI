package com.resumeai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.embedding.EmbeddingModel;
import jakarta.validation.Validation;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 独立知识库预览/导入入口，无需启动业务数据库、消息消费者或 Web 服务。 */
public final class RagKnowledgeCli {
    private RagKnowledgeCli() { }

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "preview" : args[0];
        if (args.length > 2 || !(mode.equals("preview") || mode.equals("ingest"))) {
            throw new IllegalArgumentException("Usage: RagKnowledgeCli [preview|ingest] [report.json]");
        }
        Path output = Path.of(args.length == 2 ? args[1] : "target/rag/" + mode + ".json");
        RagProperties properties = fromEnvironment(new LinkedHashMap<>(System.getenv()));
        RagService service = null;
        if (mode.equals("ingest")) {
            if (!properties.isEnabled()) throw new IllegalStateException("Set RAG_ENABLED=true for explicit ingestion");
            var beans = new StaticListableBeanFactory();
            if (properties.getEmbeddingProvider().equalsIgnoreCase("ollama")) {
                beans.addBean("ragEmbedding", new LangChain4jRagConfig().ragEmbeddingModel(properties));
            }
            service = new QdrantRagService(properties, beans.getBeanProvider(EmbeddingModel.class));
        }
        writeReport(mode, output, properties, service);
    }

    static RagProperties fromEnvironment(Map<String, Object> environment) {
        Map<String, Object> values = new LinkedHashMap<>(environment);
        // application.yml 使用的集合变量名含 QDRANT，独立 CLI 必须保持相同约定。
        if (values.containsKey("RAG_QDRANT_COLLECTION")) {
            values.put("RAG_COLLECTION", values.get("RAG_QDRANT_COLLECTION"));
        }
        var sources = ConfigurationPropertySources.from(new SystemEnvironmentPropertySource("rag-cli", values));
        RagProperties properties = new Binder(sources).bind("rag", Bindable.of(RagProperties.class))
                .orElseGet(RagProperties::new);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var violations = factory.getValidator().validate(properties);
            if (!violations.isEmpty()) {
                throw new IllegalArgumentException("Invalid RAG configuration: " + violations.stream()
                        .map(violation -> violation.getPropertyPath() + " " + violation.getMessage()).sorted().toList());
            }
        }
        return properties;
    }

    static void writeReport(String mode, Path output, RagProperties properties, RagService service) throws Exception {
        if (!(mode.equals("preview") || mode.equals("ingest"))) throw new IllegalArgumentException("Unknown mode");
        if (mode.equals("ingest") && (!properties.isEnabled() || service == null)) {
            throw new IllegalStateException("Explicitly enabled RAG service is required for ingestion");
        }
        List<RagDocument> documents = RagKnowledgeIngestionRunner.loadDocuments(properties);
        Map<String, Integer> sourceChunks = new LinkedHashMap<>();
        documents.forEach(document -> sourceChunks.merge(document.source(), 1, Integer::sum));
        int indexed = mode.equals("ingest") ? service.indexDocuments(documents) : 0;
        if (mode.equals("ingest") && indexed != documents.size()) {
            throw new IllegalStateException("Incomplete ingestion: " + indexed + "/" + documents.size());
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("mode", mode);
        report.put("algorithm", MarkdownKnowledgeChunker.ALGORITHM_VERSION);
        report.put("chunkMaxCodePoints", properties.getChunkMaxChars());
        report.put("chunkOverlapCodePoints", properties.getChunkOverlapChars());
        report.put("files", sourceChunks.size());
        report.put("chunks", documents.size());
        report.put("indexed", indexed);
        report.put("sourceChunks", sourceChunks);
        report.put("documents", documents);
        Path destination = output.toAbsolutePath().normalize();
        Files.createDirectories(destination.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(destination.toFile(), report);
        System.out.printf("RAG %s completed: files=%d chunks=%d indexed=%d report=%s%n",
                mode, sourceChunks.size(), documents.size(), indexed, destination);
    }
}
