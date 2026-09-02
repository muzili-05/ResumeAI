package com.resumeai.agent.tool;

import com.resumeai.agent.artifact.AgentArtifactCodec;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/** 统一执行类型、Bean Validation、JSON Schema 和产物 envelope 校验。 */
@Component
@RequiredArgsConstructor
public class AgentToolRunner {
    private final Validator validator;
    private final AgentJsonSchemaValidator jsonSchemaValidator;
    private final AgentArtifactCodec artifactCodec;

    public <I, O> ToolArtifactEnvelope<O> run(
            AgentTool<I, O> tool,
            AgentToolContext context,
            I input,
            List<Long> inputArtifactIds,
            String resumeContentVersion,
            String jdContentVersion
    ) {
        return execute(prepare(
                tool,
                context,
                input,
                inputArtifactIds,
                resumeContentVersion,
                jdContentVersion
        ));
    }

    /**
     * 在外部工具真正执行前完成强类型校验和输入哈希计算。
     *
     * <p>A3 必须先用该结果创建 RUNNING tool_call，再到事务外执行工具，不能在
     * 工具返回之后才补写“开始调用”的审计记录。</p>
     */
    public <I, O> PreparedInvocation<I, O> prepare(
            AgentTool<I, O> tool,
            AgentToolContext context,
            I input,
            List<Long> inputArtifactIds,
            String resumeContentVersion,
            String jdContentVersion
    ) {
        requireType(tool.inputType(), input, "输入");
        validateBean(context, "工具上下文");
        validateBean(input, "工具输入");
        AgentToolContract contract = tool.contract();
        jsonSchemaValidator.validate(
                input,
                contract.inputSchemaResource(),
                contract.inputSchema()
        );
        String inputHash = artifactCodec.encode(input).contentHash();
        return new PreparedInvocation<>(
                tool,
                context,
                input,
                List.copyOf(inputArtifactIds),
                inputHash,
                resumeContentVersion,
                jdContentVersion
        );
    }

    /** 在事务外执行已经通过输入检查的工具，并验证输出 Schema。 */
    public <I, O> ToolArtifactEnvelope<O> execute(
            PreparedInvocation<I, O> prepared
    ) {
        AgentTool<I, O> tool = prepared.tool();
        AgentToolContract contract = tool.contract();
        O output = tool.execute(prepared.context(), prepared.input());
        requireType(tool.outputType(), output, "输出");
        validateBean(output, "工具输出");
        jsonSchemaValidator.validate(
                output,
                contract.outputSchemaResource(),
                contract.outputSchema()
        );
        ToolArtifactEnvelope<O> envelope = new ToolArtifactEnvelope<>(
                contract.toolName(),
                contract.toolVersion(),
                contract.inputSchema(),
                contract.outputSchema(),
                contract.schemaVersion(),
                prepared.inputArtifactIds(),
                prepared.inputHash(),
                prepared.resumeContentVersion(),
                prepared.jdContentVersion(),
                output
        );
        validateBean(envelope, "工具产物 envelope");
        return envelope;
    }

    public record PreparedInvocation<I, O>(
            AgentTool<I, O> tool,
            AgentToolContext context,
            I input,
            List<Long> inputArtifactIds,
            String inputHash,
            String resumeContentVersion,
            String jdContentVersion
    ) {
        public PreparedInvocation {
            inputArtifactIds = List.copyOf(inputArtifactIds);
        }
    }

    private void requireType(Class<?> expected, Object value, String label) {
        if (value == null || !expected.isInstance(value)) {
            throw new AgentToolSchemaValidationException(
                    label + "类型不符合工具契约: " + expected.getSimpleName()
            );
        }
    }

    private void validateBean(Object value, String label) {
        Set<ConstraintViolation<Object>> violations = validator.validate(value);
        if (!violations.isEmpty()) {
            String fields = violations.stream()
                    .map(item -> item.getPropertyPath().toString())
                    .distinct()
                    .sorted()
                    .limit(8)
                    .reduce((left, right) -> left + "," + right)
                    .orElse("unknown");
            throw new AgentToolSchemaValidationException(
                    label + "违反强类型约束，字段=" + fields
            );
        }
    }
}
