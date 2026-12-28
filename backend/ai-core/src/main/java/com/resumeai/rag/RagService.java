package com.resumeai.rag;

import com.resumeai.aicontract.RagSearchResult;
import java.util.List;

public interface RagService {
    /** 检索公共资料和 owner 本人的资料；owner 为空时只查公共资料。 */
    List<RagSearchResult> search(String query, Integer topK, String owner);

    /** 只检索公共资料。 */
    default List<RagSearchResult> search(String query, Integer topK) {
        return search(query, topK, null);
    }

    /** 幂等导入；有版本的同一来源必须传入完整快照，成功后清理该来源本应用管理的旧版本。 */
    int indexDocuments(List<RagDocument> documents);

    /** 删除一个来源的全部片段，来源不存在时不报错。 */
    void deleteSource(String source);
}
