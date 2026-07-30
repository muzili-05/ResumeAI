package com.resumeai.agent.service;

/**
 * 表示当前线程持有的步骤执行令牌已经过期。
 *
 * <p>该异常不是业务失败；调用方必须丢弃迟到结果，不能覆盖恢复线程的新检查点。</p>
 */
public class AgentExecutionSupersededException extends RuntimeException {
    public AgentExecutionSupersededException(String message) {
        super(message);
    }
}
