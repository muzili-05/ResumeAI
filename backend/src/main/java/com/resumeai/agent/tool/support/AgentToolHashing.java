package com.resumeai.agent.tool.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** A2 稳定标识和内容指纹共用的 SHA-256 工具。 */
public final class AgentToolHashing {
    private AgentToolHashing() {
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception exception) {
            throw new IllegalStateException("无法生成 Agent 内容指纹", exception);
        }
    }
}
