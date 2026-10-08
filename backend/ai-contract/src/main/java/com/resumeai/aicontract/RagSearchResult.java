package com.resumeai.aicontract;

public record RagSearchResult(String id, double score, String content, String source, String section) {
    public RagSearchResult(String id, double score, String content, String source) {
        this(id, score, content, source, "");
    }
}