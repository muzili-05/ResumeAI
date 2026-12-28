package com.resumeai.outbox.service;

/**
 * 在业务事务中登记可靠事件，调用方不直接连接 RabbitMQ。
 */
public interface OutboxService {
    /**
     * 为刚上传的简历创建解析事件；该插入与 resumes 插入共享同一事务。
     */
    void enqueueResumeParsing(Long resumeId);

    /** 在当前事务里登记一次知识库同步。 */
    void enqueueKnowledgeSync(Long documentId);
}
