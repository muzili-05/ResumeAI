package com.resumeai.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.resumeai.knowledge.model.KnowledgeStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 知识库文档实体。 */
@TableName("knowledge_documents")
@Getter
@Setter
public class KnowledgeDocumentEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String ownerUsername;
    private String filename;
    /** 原文件字节数。 */
    private Long fileSize;
    /** 提取出的全文，可能很大，列表查询不读。 */
    private String content;
    private KnowledgeStatus status;
    /** 入库的片段数。 */
    private Integer chunkCount;
    private String errorMessage;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
