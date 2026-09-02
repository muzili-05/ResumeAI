package com.resumeai.agent.confirmation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.model.HumanConfirmationAnswerPayload;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 人工确认 JSON 字段的单一序列化入口。 */
@Component
@RequiredArgsConstructor
public class HumanConfirmationJsonCodec {
    private static final TypeReference<
            List<EvidenceFactCheckModels.ConfirmationDecision>> OPTIONS_TYPE =
            new TypeReference<>() {
            };

    private final ObjectMapper objectMapper;

    public String writeOptions(
            List<EvidenceFactCheckModels.ConfirmationDecision> options
    ) {
        return write(options, "无法序列化人工确认选项");
    }

    public List<EvidenceFactCheckModels.ConfirmationDecision> readOptions(
            String optionsJson
    ) {
        try {
            return List.copyOf(objectMapper.readValue(
                    optionsJson,
                    OPTIONS_TYPE
            ));
        } catch (Exception exception) {
            throw new IllegalStateException("人工确认选项 JSON 已损坏", exception);
        }
    }

    public String writeAnswer(HumanConfirmationAnswerPayload answer) {
        return write(answer, "无法序列化人工确认答案");
    }

    public HumanConfirmationAnswerPayload readAnswer(String answerJson) {
        try {
            return objectMapper.readValue(
                    answerJson,
                    HumanConfirmationAnswerPayload.class
            );
        } catch (Exception exception) {
            throw new IllegalStateException("人工确认答案 JSON 已损坏", exception);
        }
    }

    private String write(Object value, String message) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException(message, exception);
        }
    }
}
