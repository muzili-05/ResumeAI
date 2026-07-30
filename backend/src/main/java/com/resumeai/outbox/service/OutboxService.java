package com.resumeai.outbox.service;

/**
 * 在业务事务中登记可靠事件，调用方不直接连接 RabbitMQ。
 */
public interface OutboxService {
    /**
     * 为刚上传的简历创建解析事件；该插入与 resumes 插入共享同一事务。
     */
    void enqueueResumeParsing(Long resumeId);

    /**
     * 为可执行 Agent Job 创建幂等调度事件。
     *
     * <p>调用方事务必须已经写好 Job、Run 和初始 Step。相同 Job/Run/version
     * 生成相同 eventId，重复 HTTP 请求不会制造重复 Outbox 行。</p>
     */
    void enqueueAgentJobReady(Long jobId, Long runId, Integer runVersion);
}
