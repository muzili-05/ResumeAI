package com.resumeai.rag;

/** 待写入向量库的知识片段。 */
public record RagDocument(
        String source,
        String content,
        String section,
        int chunkIndex,
        String documentVersion
) {
    public RagDocument(String source, String content) {
        this(source, content, "", 0, "");
    }
}