package com.resumeai.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 直接验证 A2 JSON Schema 的拒绝路径。
 *
 * <p>这里故意使用 {@link com.fasterxml.jackson.databind.JsonNode} 构造 DTO 无法表达的
 * 非法 JSON，证明校验器能够拒绝额外字段、缺字段和未知枚举。</p>
 */
class AgentToolSchemaContractTest {
    private static final String JD_INPUT_SCHEMA =
            "agent/schemas/jd-analysis-input-v1.schema.json";
    private static final String GAP_OUTPUT_SCHEMA =
            "agent/schemas/gap-report-v1.schema.json";

    private ObjectMapper objectMapper;
    private AgentJsonSchemaValidator validator;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        validator = new AgentJsonSchemaValidator(objectMapper);
    }

    @Test
    void shouldRejectAdditionalProperties() {
        ObjectNode input = validJdInput();
        input.put("unexpectedInstruction", "A2_SCHEMA_PRIVATE_CANARY");

        assertThatThrownBy(() -> validator.validate(
                input,
                JD_INPUT_SCHEMA,
                AgentToolContracts.JD_ANALYZER.inputSchema()
        ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageContaining(
                        AgentToolContracts.JD_ANALYZER.inputSchema()
                )
                // 校验异常只允许暴露 Schema 和错误数，不能回显敏感输入。
                .hasMessageNotContaining("A2_SCHEMA_PRIVATE_CANARY");
    }

    @Test
    void shouldRejectMissingRequiredField() {
        ObjectNode input = validJdInput();
        input.remove("jdContentVersion");

        assertThatThrownBy(() -> validator.validate(
                input,
                JD_INPUT_SCHEMA,
                AgentToolContracts.JD_ANALYZER.inputSchema()
        ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageContaining(
                        AgentToolContracts.JD_ANALYZER.inputSchema()
                );
    }

    @Test
    void shouldRejectUnknownGapStatus() {
        ObjectNode report = validGapReport();
        ((ObjectNode) report.withArray("findings").get(0))
                .put("status", "SUPPORTED");

        assertThatThrownBy(() -> validator.validate(
                report,
                GAP_OUTPUT_SCHEMA,
                AgentToolContracts.GAP_ANALYZER.outputSchema()
        ))
                .isInstanceOf(AgentToolSchemaValidationException.class)
                .hasMessageContaining(
                        AgentToolContracts.GAP_ANALYZER.outputSchema()
                );
    }

    private ObjectNode validJdInput() {
        ObjectNode input = objectMapper.createObjectNode();
        input.put("jobDescription", "要求掌握 Java");
        input.put("jdContentVersion", "jdv_" + "a".repeat(64));
        return input;
    }

    private ObjectNode validGapReport() {
        ObjectNode report = objectMapper.createObjectNode();
        report.put("jdProfileArtifactId", 101);
        report.put("evidenceArtifactId", 102);
        report.put("jdContentVersion", "jdv_" + "a".repeat(64));
        report.put("resumeContentVersion", "rv_" + "b".repeat(64));
        report.put("score", 0);
        report.put("totalRequirements", 1);
        report.put("matchedCount", 0);
        report.put("partialCount", 0);
        report.put("unknownCount", 1);

        ObjectNode finding = report.putArray("findings").addObject();
        finding.put("requirementId", "jdr_" + "c".repeat(64));
        finding.put("requirementText", "要求掌握 Kafka");
        finding.put("status", "UNKNOWN");
        finding.put("action", "NEED_CONFIRMATION");
        finding.putArray("evidenceIds");
        finding.putArray("matchedTerms");
        finding.putArray("missingTerms").add("kafka");
        finding.put("reason", "没有可引用证据");
        finding.put("confirmationQuestion", "请补充真实经历。");
        return report;
    }
}
