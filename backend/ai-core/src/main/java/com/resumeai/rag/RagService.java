package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import java.util.List;

public interface RagService {
    List<RagSearchResult> search(String query, Integer topK);

    /** 幂等导入；有版本的同一来源必须传入完整快照，成功后清理该来源本应用管理的旧版本。 */
    int indexDocuments(List<RagDocument> documents);
}
