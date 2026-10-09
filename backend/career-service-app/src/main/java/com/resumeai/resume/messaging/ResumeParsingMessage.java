package com.resumeai.resume.messaging;

/**
 * RabbitMQ 中的简历解析任务。
 *
 * <p>消息只携带稳定的数据库主键。文件路径等可变信息由消费者从数据库重新读取。</p>
 *
 * @param resumeId 简历主键
 * @param requestId 发起上传的请求标识，用于串联 API、Worker 与 AI 日志；旧消息中不存在时为 {@code null}
 */
public record ResumeParsingMessage(Long resumeId, String requestId) {
    public ResumeParsingMessage(Long resumeId) {
        this(resumeId, null);
    }
}
