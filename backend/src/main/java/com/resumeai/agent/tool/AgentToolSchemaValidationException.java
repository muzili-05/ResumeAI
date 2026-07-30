package com.resumeai.agent.tool;

/** 工具输入或输出没有满足版本化 JSON Schema/Bean Validation。 */
public class AgentToolSchemaValidationException extends IllegalStateException {
    public AgentToolSchemaValidationException(String message) {
        super(message);
    }

    public AgentToolSchemaValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
