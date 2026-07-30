package com.resumeai.aijob.event;

/**
 * 数据库任务提交后触发的本地调度事件。
 *
 * @param jobId AI 任务编号
 */
public record AiJobReadyEvent(Long jobId) {
}
