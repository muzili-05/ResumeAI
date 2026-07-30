package com.resumeai.agent.tool;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只允许调用 Spring 容器中显式注册的强类型工具。
 *
 * <p>查找键必须同时包含名称和版本；绝不根据模型输出反射类名、Bean 名或 URL。</p>
 */
@Component
public class AgentToolRegistry {
    private final Map<AgentToolKey, AgentToolDescriptor> descriptors;
    private final String registryHash;

    public AgentToolRegistry(List<AgentTool<?, ?>> tools) {
        LinkedHashMap<AgentToolKey, AgentToolDescriptor> values =
                new LinkedHashMap<>();
        tools.stream()
                .map(AgentToolDescriptor::from)
                .sorted((left, right) -> left.key().compareTo(right.key()))
                .forEach(descriptor -> {
                    AgentToolDescriptor previous =
                            values.putIfAbsent(descriptor.key(), descriptor);
                    if (previous != null) {
                        throw new AgentToolRegistryException(
                                "工具名称和版本重复注册"
                        );
                    }
                });
        this.descriptors = Map.copyOf(values);
        this.registryHash = hash(values.values().stream()
                .map(AgentToolRegistry::contractFingerprint)
                .toList());
    }

    public AgentToolDescriptor require(String name, String version) {
        return require(new AgentToolKey(name, version));
    }

    public AgentToolDescriptor require(AgentToolKey key) {
        AgentToolDescriptor descriptor = descriptors.get(key);
        if (descriptor == null) {
            throw new AgentToolRegistryException("工具未在白名单注册");
        }
        return descriptor;
    }

    public boolean contains(AgentToolKey key) {
        return descriptors.containsKey(key);
    }

    public List<AgentToolDescriptor> descriptors() {
        return descriptors.values().stream()
                .sorted((left, right) -> left.key().compareTo(right.key()))
                .toList();
    }

    /** 对排序后的工具与 Schema 契约计算稳定哈希，用于计划重放审计。 */
    public String registryHash() {
        return registryHash;
    }

    private static String contractFingerprint(AgentToolDescriptor descriptor) {
        AgentToolContract contract = descriptor.contract();
        return String.join(
                "|",
                contract.toolName(),
                contract.toolVersion(),
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                contract.inputSchemaResource(),
                contract.outputSchemaResource(),
                resourceHash(contract.inputSchemaResource()),
                resourceHash(contract.outputSchemaResource()),
                descriptor.inputType().getName(),
                descriptor.outputType().getName()
        );
    }

    private static String hash(List<String> values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String source = String.join("\n", values);
            return HexFormat.of().formatHex(
                    digest.digest(source.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception exception) {
            throw new AgentToolRegistryException("无法计算工具注册表哈希");
        }
    }

    private static String resourceHash(String resource) {
        try (var input = new ClassPathResource(resource).getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.readAllBytes()));
        } catch (Exception exception) {
            throw new AgentToolRegistryException(
                    "无法读取工具 Schema 资源"
            );
        }
    }
}
