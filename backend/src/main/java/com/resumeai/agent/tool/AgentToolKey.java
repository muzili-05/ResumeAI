package com.resumeai.agent.tool;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 工具名称和版本组成的稳定注册键，避免仅按名称误用不兼容版本。 */
public record AgentToolKey(
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,63}") String name,
        @NotBlank @Pattern(regexp = "[0-9]+\\.[0-9]+\\.[0-9]+") String version
) implements Comparable<AgentToolKey> {
    private static final java.util.regex.Pattern NAME =
            java.util.regex.Pattern.compile("[a-z][a-z0-9-]{1,63}");
    private static final java.util.regex.Pattern VERSION =
            java.util.regex.Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+");

    public AgentToolKey {
        if (name == null || !NAME.matcher(name).matches()
                || version == null || !VERSION.matcher(version).matches()) {
            throw new AgentToolRegistryException("工具名称或版本格式不正确");
        }
    }

    public static AgentToolKey from(AgentToolContract contract) {
        if (contract == null) {
            throw new AgentToolRegistryException("工具缺少契约");
        }
        return new AgentToolKey(contract.toolName(), contract.toolVersion());
    }

    @Override
    public int compareTo(AgentToolKey other) {
        int byName = name.compareTo(other.name);
        return byName != 0 ? byName : version.compareTo(other.version);
    }
}
