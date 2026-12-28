package com.resumeai.rag;

import com.resumeai.aicontract.KnowledgeIndexRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** 把用户上传的文档写入或移出向量库。 */
@Service
@RequiredArgsConstructor
public class UserKnowledgeService {
    private final RagService ragService;
    private final RagProperties properties;

    /** 切片并入库，返回片段数；文档没有正文时返回 0。 */
    public int index(KnowledgeIndexRequest request) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("知识库检索未启用（RAG_ENABLED=false）");
        }
        List<RagDocument> chunks = MarkdownKnowledgeChunker.chunk(source(request.documentId()), request.text(),
                        properties.getChunkMaxChars(), properties.getChunkOverlapChars()).stream()
                .map(chunk -> chunk.ownedBy(request.owner(), request.title()))
                .toList();
        return ragService.indexDocuments(chunks);
    }

    /** 删除一份文档的全部片段，重复删除不报错。 */
    public void delete(Long documentId) {
        ragService.deleteSource(source(documentId));
    }

    /** 用文档编号当来源标识；用文件名会和内置资料或别人的同名文件互相覆盖。 */
    private static String source(Long documentId) {
        return "user-doc:" + documentId;
    }
}
