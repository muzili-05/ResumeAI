package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.EvidenceTraceabilityValidator;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentTermNormalizer;
import com.resumeai.agent.tool.support.AgentToolHashing;
import com.resumeai.agent.tool.support.SourceTextSegmenter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 从简历原文生成可复核证据。
 *
 * <p>模型无权提供 evidenceId 或 offset；两者完全由服务端原文生成。</p>
 */
@Component
@RequiredArgsConstructor
public class ResumeEvidenceExtractorTool
        implements AgentTool<
        ResumeEvidenceModels.Input,
        ResumeEvidenceModels.EvidenceSet
        > {
    private static final int MAX_EVIDENCE = 200;
    private static final int MAX_SOURCE_CHARS = 1000;

    private final EvidenceTraceabilityValidator traceabilityValidator;

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR;
    }

    @Override
    public Class<ResumeEvidenceModels.Input> inputType() {
        return ResumeEvidenceModels.Input.class;
    }

    @Override
    public Class<ResumeEvidenceModels.EvidenceSet> outputType() {
        return ResumeEvidenceModels.EvidenceSet.class;
    }

    @Override
    public ResumeEvidenceModels.EvidenceSet execute(
            AgentToolContext context,
            ResumeEvidenceModels.Input input
    ) {
        List<ResumeEvidenceModels.Evidence> evidence = new ArrayList<>();
        for (var segment : SourceTextSegmenter.resumeSegments(
                input.resumeText(),
                MAX_SOURCE_CHARS,
                MAX_EVIDENCE
        )) {
            ResumeEvidenceModels.EvidenceType type = type(segment.text());
            String sourceHash = AgentToolHashing.sha256(segment.text());
            String evidenceId = "ev_" + AgentToolHashing.sha256(
                    input.resumeId()
                            + "|" + input.resumeContentVersion()
                            + "|" + segment.start()
                            + "|" + segment.end()
                            + "|" + sourceHash
            );
            evidence.add(new ResumeEvidenceModels.Evidence(
                    evidenceId,
                    type,
                    sectionName(type),
                    segment.text(),
                    sourceHash,
                    segment.start(),
                    segment.end(),
                    segment.lineStart(),
                    segment.lineEnd(),
                    null,
                    terms(segment.text(), type),
                    AgentTermNormalizer.isInstructionLike(segment.text())
                            || AgentTermNormalizer.isNegatedAssertion(segment.text())
                            ? List.of()
                            : AgentTermNormalizer.extractNumbers(segment.text())
            ));
        }
        ResumeEvidenceModels.EvidenceSet result =
                new ResumeEvidenceModels.EvidenceSet(
                        input.resumeId(),
                        input.resumeContentVersion(),
                        input.sourceSha256(),
                        evidence
                );
        traceabilityValidator.validateEvidenceSet(input, result);
        return result;
    }

    private ResumeEvidenceModels.EvidenceType type(String source) {
        String value = AgentTermNormalizer.normalize(source);
        if (containsAny(value, "本科", "硕士", "学历", "教育", "大学", "学院")) {
            return ResumeEvidenceModels.EvidenceType.EDUCATION;
        }
        if (containsAny(value, "获奖", "奖项", "竞赛", "提升", "降低", "优化")) {
            return ResumeEvidenceModels.EvidenceType.ACHIEVEMENT;
        }
        if (containsAny(value, "项目", "系统", "平台")) {
            return ResumeEvidenceModels.EvidenceType.PROJECT;
        }
        if (containsAny(value, "公司", "实习", "工作", "负责", "参与", "主导")) {
            return ResumeEvidenceModels.EvidenceType.EXPERIENCE;
        }
        if (!AgentTermNormalizer.extractTerms(source).isEmpty()
                || containsAny(value, "技能", "熟悉", "掌握")) {
            return ResumeEvidenceModels.EvidenceType.SKILL;
        }
        return ResumeEvidenceModels.EvidenceType.STATEMENT;
    }

    private List<String> terms(
            String source,
            ResumeEvidenceModels.EvidenceType type
    ) {
        if (AgentTermNormalizer.isInstructionLike(source)
                || AgentTermNormalizer.isNegatedAssertion(source)) {
            return List.of();
        }
        LinkedHashSet<String> values =
                new LinkedHashSet<>(AgentTermNormalizer.extractTerms(source));
        if (type == ResumeEvidenceModels.EvidenceType.EDUCATION) {
            values.add("domain:education");
        }
        if (type == ResumeEvidenceModels.EvidenceType.EXPERIENCE
                && containsAny(
                AgentTermNormalizer.normalize(source),
                "负责",
                "主导",
                "参与",
                "团队"
        )) {
            values.add("domain:responsibility");
        }
        return values.stream().limit(40).toList();
    }

    private String sectionName(ResumeEvidenceModels.EvidenceType type) {
        return switch (type) {
            case SKILL -> "技能";
            case EXPERIENCE -> "经历";
            case PROJECT -> "项目";
            case EDUCATION -> "教育";
            case ACHIEVEMENT -> "成果";
            case STATEMENT -> "其他";
        };
    }

    private boolean containsAny(String source, String... candidates) {
        for (String candidate : candidates) {
            if (source.contains(candidate)) {
                return true;
            }
        }
        return false;
    }
}
