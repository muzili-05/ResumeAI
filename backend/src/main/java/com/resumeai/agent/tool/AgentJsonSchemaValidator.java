package com.resumeai.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 使用 Draft 2020-12 在工具边界校验真实序列化 JSON。 */
@Component
@RequiredArgsConstructor
public class AgentJsonSchemaValidator {
    private final ObjectMapper objectMapper;
    private final SchemaRegistry registry =
            SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private final Map<String, Schema> cache = new ConcurrentHashMap<>();

    public void validate(Object value, String resource, String schemaId) {
        try {
            String json = objectMapper.writeValueAsString(value);
            var errors = schema(resource).validate(json, InputFormat.JSON);
            if (!errors.isEmpty()) {
                // 错误对象可能包含输入值，日志/异常只保留数量，避免泄露简历原文。
                throw new AgentToolSchemaValidationException(
                        "工具数据不符合 Schema " + schemaId
                                + "，错误数=" + errors.size()
                );
            }
        } catch (AgentToolSchemaValidationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new AgentToolSchemaValidationException(
                    "无法校验工具 Schema " + schemaId,
                    exception
            );
        }
    }

    private Schema schema(String resource) {
        return cache.computeIfAbsent(resource, this::load);
    }

    private Schema load(String resource) {
        try {
            String content = new ClassPathResource(resource)
                    .getContentAsString(StandardCharsets.UTF_8);
            return registry.getSchema(content, InputFormat.JSON);
        } catch (Exception exception) {
            throw new AgentToolSchemaValidationException(
                    "无法加载工具 Schema " + resource,
                    exception
            );
        }
    }
}
