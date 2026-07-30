package com.resumeai.resume.messaging;

/**
 * RabbitMQ 中的简历解析任务。
 *
 * <p>消息只携带稳定的数据库主键。文件路径等可变信息由消费者从数据库重新读取。</p>
 */
public record ResumeParsingMessage(Long resumeId) {
}
