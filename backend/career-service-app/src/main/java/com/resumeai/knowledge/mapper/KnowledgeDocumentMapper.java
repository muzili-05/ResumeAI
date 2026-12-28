package com.resumeai.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.knowledge.entity.KnowledgeDocumentEntity;
import com.resumeai.knowledge.model.KnowledgeStatus;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** 知识库文档数据访问。 */
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocumentEntity> {
    /** 处理中的文档不能删除，否则入库会在删除之后继续写向量；影响 0 行表示不允许。 */
    @Update("""
            UPDATE knowledge_documents
            SET status = 'DELETING',
                error_message = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status <> 'PROCESSING'
            """)
    int markDeleting(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 状态仍是 from 时才改成 to，重复消息和迟到结果影响 0 行。 */
    @Update("""
            UPDATE knowledge_documents
            SET status = #{to},
                chunk_count = #{chunkCount},
                error_message = #{errorMessage},
                update_time = #{now}
            WHERE id = #{id}
              AND status = #{from}
            """)
    int changeStatus(
            @Param("id") Long id,
            @Param("from") KnowledgeStatus from,
            @Param("to") KnowledgeStatus to,
            @Param("chunkCount") int chunkCount,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );
}
