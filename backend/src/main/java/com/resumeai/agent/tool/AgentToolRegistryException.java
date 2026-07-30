package com.resumeai.agent.tool;

/** 工具注册冲突、契约错误或白名单查找失败。 */
public class AgentToolRegistryException extends RuntimeException {
    public AgentToolRegistryException(String message) {
        super(message);
    }
}
