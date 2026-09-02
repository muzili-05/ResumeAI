package com.resumeai.rag;

import java.util.List;

public interface RagService {
    List<RagSearchResult> search(String query, Integer topK);

    /** 将知识片段幂等写入向量库，供一次性导入任务使用。 */
    int indexDocuments(List<RagDocument> documents);
}
