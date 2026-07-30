package com.resumeai.agent.tool;

import org.springframework.core.io.ClassPathResource;

import java.util.Objects;

/**
 * Registry 中的只读工具描述。
 *
 * <p>Schema 资源和 Java 类型来自服务端 Bean，Planner 无权提供或覆盖。</p>
 */
public record AgentToolDescriptor(
        AgentToolKey key,
        AgentToolContract contract,
        Class<?> inputType,
        Class<?> outputType,
        AgentTool<?, ?> tool
) {
    public AgentToolDescriptor {
        Objects.requireNonNull(key, "工具注册键不能为空");
        Objects.requireNonNull(contract, "工具契约不能为空");
        Objects.requireNonNull(inputType, "工具输入类型不能为空");
        Objects.requireNonNull(outputType, "工具输出类型不能为空");
        Objects.requireNonNull(tool, "工具实例不能为空");
    }

    public static AgentToolDescriptor from(AgentTool<?, ?> tool) {
        if (tool == null) {
            throw new AgentToolRegistryException("工具实例不能为空");
        }
        AgentToolContract contract = tool.contract();
        AgentToolKey key = AgentToolKey.from(contract);
        if (tool.inputType() == null || tool.outputType() == null) {
            throw new AgentToolRegistryException("工具输入输出类型不能为空");
        }
        requireContractField(contract.inputSchema(), "inputSchema");
        requireContractField(contract.outputSchema(), "outputSchema");
        requireContractField(contract.schemaVersion(), "schemaVersion");
        requireContractField(contract.inputSchemaResource(), "inputSchemaResource");
        requireContractField(contract.outputSchemaResource(), "outputSchemaResource");
        requireSchemaResource(contract.inputSchemaResource(), "inputSchemaResource");
        requireSchemaResource(contract.outputSchemaResource(), "outputSchemaResource");
        return new AgentToolDescriptor(
                key,
                contract,
                tool.inputType(),
                tool.outputType(),
                tool
        );
    }

    private static void requireContractField(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new AgentToolRegistryException("工具契约字段不能为空: " + field);
        }
    }

    private static void requireSchemaResource(String value, String field) {
        if (!new ClassPathResource(value).exists()) {
            throw new AgentToolRegistryException(
                    "工具 Schema 资源不存在: " + field
            );
        }
    }
}
