package com.resumeai.agent.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumeai.agent.entity.AgentArtifactEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.TreeMap;

/**
 * 统一生成和校验 Artifact 的规范 JSON 与 SHA-256。
 *
 * <p>MySQL JSON 可能调整字段顺序，因此哈希前递归排序对象字段，避免把等价 JSON
 * 错判为损坏。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentArtifactCodec {
    private final ObjectMapper objectMapper;

    public EncodedArtifact encode(Object value) {
        try {
            JsonNode canonical = canonicalize(objectMapper.valueToTree(value));
            String json = objectMapper.writeValueAsString(canonical);
            return new EncodedArtifact(json, sha256(json));
        } catch (Exception exception) {
            throw new IllegalStateException("无法序列化 Agent 产物", exception);
        }
    }

    public JsonNode readVerified(AgentArtifactEntity artifact) {
        try {
            JsonNode canonical = canonicalize(objectMapper.readTree(artifact.getContentJson()));
            String json = objectMapper.writeValueAsString(canonical);
            if (!sha256(json).equals(artifact.getContentHash())) {
                throw new IllegalStateException(
                        "Agent 产物完整性校验失败，artifactId=" + artifact.getId()
                );
            }
            return canonical;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "无法读取 Agent 产物，artifactId=" + artifact.getId(),
                    exception
            );
        }
    }

    public <T> T readVerified(AgentArtifactEntity artifact, Class<T> type) {
        try {
            return objectMapper.treeToValue(readVerified(artifact), type);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Agent 产物类型不兼容，artifactId=" + artifact.getId(),
                    exception
            );
        }
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            ObjectNode result = objectMapper.createObjectNode();
            TreeMap<String, JsonNode> fields = new TreeMap<>();
            node.fields().forEachRemaining(entry -> fields.put(entry.getKey(), entry.getValue()));
            fields.forEach((key, value) -> result.set(key, canonicalize(value)));
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = objectMapper.createArrayNode();
            node.forEach(value -> result.add(canonicalize(value)));
            return result;
        }
        return node;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception exception) {
            throw new IllegalStateException("无法计算 Agent 产物哈希", exception);
        }
    }

    public record EncodedArtifact(String contentJson, String contentHash) {
    }
}
