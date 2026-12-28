package com.resumeai.rag;

/** 待写入向量库的知识片段；owner 为空表示公共资料，title 是用户文档的文件名。 */
public record RagDocument(
        String source,
        String content,
        String section,
        int chunkIndex,
        String documentVersion,
        String owner,
        String title
) {
    /** 公共资料片段。 */
    public RagDocument(String source, String content, String section, int chunkIndex, String documentVersion) {
        this(source, content, section, chunkIndex, documentVersion, null, null);
    }

    /** 公共资料的单段文本。 */
    public RagDocument(String source, String content) {
        this(source, content, "", 0, "");
    }

    /** 标上归属用户和文件名。 */
    RagDocument ownedBy(String owner, String title) {
        return new RagDocument(source, content, section, chunkIndex, documentVersion, owner, title);
    }
}