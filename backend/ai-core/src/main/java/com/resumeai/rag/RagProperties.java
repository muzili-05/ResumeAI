package com.resumeai.rag;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "rag")
@Validated
public class RagProperties {
    private boolean enabled = false;
    @NotBlank
    private String qdrantUrl = "http://localhost:6333";
    @NotBlank
    private String collection = "resumeai_knowledge";
    @NotBlank
    private String embeddingBaseUrl = "http://localhost:11434";
    private String embeddingApiKey = "";
    @NotBlank
    private String embeddingProvider = "ollama";
    @NotBlank
    private String embeddingModel = "bge-m3";
    @Min(1) private int embeddingDimension = 1024;
    @Min(1) private int topK = 5;
    @Min(1) private int maxSearchK = 20;
    // bge-m3 实测（评测集 v2）：正例预期文档最高分 ≥ 0.542，无关问题最高 0.499，取两者中点；见 scripts/verify-rag-semantic.ps1。
    @DecimalMin("0.0") @DecimalMax("1.0") private double minScore = 0.52;
    @Min(1) private int queryMaxLength = 2000;
    @Min(1) private int maxContextChars = 2400;
    @Min(1) private int maxResultContentChars = 700;
    @Min(1) private int chunkMaxChars = 1200;
    @Min(0) private int chunkOverlapChars = 150;
    @Min(1) private int connectTimeoutMs = 1000;
    @Min(1) private int readTimeoutMs = 5000;
    @Min(1) private int embeddingTimeoutMs = 30000;
    // CPU 上一个长片段要 2~3 秒，一批必须能在 embeddingTimeoutMs 内算完。
    @Min(1) private int ingestBatchSize = 4;
    private boolean ingestOnStartup = false;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getQdrantUrl() { return qdrantUrl; }
    public void setQdrantUrl(String qdrantUrl) { this.qdrantUrl = qdrantUrl; }
    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }
    public String getEmbeddingBaseUrl() { return embeddingBaseUrl; }
    public void setEmbeddingBaseUrl(String embeddingBaseUrl) { this.embeddingBaseUrl = embeddingBaseUrl; }
    public String getEmbeddingApiKey() { return embeddingApiKey; }
    public void setEmbeddingApiKey(String embeddingApiKey) { this.embeddingApiKey = embeddingApiKey; }
    public String getEmbeddingProvider() { return embeddingProvider; }
    public void setEmbeddingProvider(String embeddingProvider) { this.embeddingProvider = embeddingProvider; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    public int getEmbeddingDimension() { return embeddingDimension; }
    public void setEmbeddingDimension(int embeddingDimension) { this.embeddingDimension = embeddingDimension; }
    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }
    public int getMaxSearchK() { return maxSearchK; }
    public void setMaxSearchK(int maxSearchK) { this.maxSearchK = maxSearchK; }
    public double getMinScore() { return minScore; }
    public void setMinScore(double minScore) { this.minScore = minScore; }
    public int getQueryMaxLength() { return queryMaxLength; }
    public void setQueryMaxLength(int queryMaxLength) { this.queryMaxLength = queryMaxLength; }
    public int getMaxContextChars() { return maxContextChars; }
    public void setMaxContextChars(int maxContextChars) { this.maxContextChars = maxContextChars; }
    public int getMaxResultContentChars() { return maxResultContentChars; }
    public void setMaxResultContentChars(int maxResultContentChars) { this.maxResultContentChars = maxResultContentChars; }
    public int getChunkMaxChars() { return chunkMaxChars; }
    public void setChunkMaxChars(int chunkMaxChars) { this.chunkMaxChars = chunkMaxChars; }
    public int getChunkOverlapChars() { return chunkOverlapChars; }
    public void setChunkOverlapChars(int chunkOverlapChars) { this.chunkOverlapChars = chunkOverlapChars; }
    public int getConnectTimeoutMs() { return connectTimeoutMs; }
    public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
    public int getReadTimeoutMs() { return readTimeoutMs; }
    public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    public int getEmbeddingTimeoutMs() { return embeddingTimeoutMs; }
    public void setEmbeddingTimeoutMs(int embeddingTimeoutMs) { this.embeddingTimeoutMs = embeddingTimeoutMs; }
    public int getIngestBatchSize() { return ingestBatchSize; }
    public void setIngestBatchSize(int ingestBatchSize) { this.ingestBatchSize = ingestBatchSize; }
    public boolean isIngestOnStartup() { return ingestOnStartup; }
    public void setIngestOnStartup(boolean ingestOnStartup) { this.ingestOnStartup = ingestOnStartup; }

    @AssertTrue(message = "rag.chunk-overlap-chars must be less than rag.chunk-max-chars")
    public boolean isChunkWindowValid() { return chunkOverlapChars < chunkMaxChars; }

    @AssertTrue(message = "rag.top-k must not exceed rag.max-search-k")
    public boolean isSearchWindowValid() { return topK <= maxSearchK; }
}
