package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.EvidenceTraceabilityValidator;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.support.AgentTermNormalizer;
import com.resumeai.agent.tool.support.AgentToolHashing;
import com.resumeai.agent.tool.support.SourceTextSegmenter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** 把 JD 原文拆成带服务端位置锚点的确定性要求列表。 */
@Component
@RequiredArgsConstructor
public class JdAnalyzerTool
        implements AgentTool<JdAnalysisModels.Input, JdAnalysisModels.Profile> {
    private static final int MAX_REQUIREMENTS = 100;
    private static final int MAX_SOURCE_CHARS = 1000;

    private final EvidenceTraceabilityValidator traceabilityValidator;

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.JD_ANALYZER;
    }

    @Override
    public Class<JdAnalysisModels.Input> inputType() {
        return JdAnalysisModels.Input.class;
    }

    @Override
    public Class<JdAnalysisModels.Profile> outputType() {
        return JdAnalysisModels.Profile.class;
    }

    @Override
    public JdAnalysisModels.Profile execute(
            AgentToolContext context,
            JdAnalysisModels.Input input
    ) {
        String sourceHash = AgentToolHashing.sha256(input.jobDescription());
        List<JdAnalysisModels.Requirement> requirements = new ArrayList<>();
        int order = 1;
        for (var segment : SourceTextSegmenter.jdSegments(
                input.jobDescription(),
                MAX_SOURCE_CHARS,
                MAX_REQUIREMENTS
        )) {
            JdAnalysisModels.Category category = category(segment.text());
            List<String> terms = terms(segment.text(), category);
            String requirementId = "jdr_" + AgentToolHashing.sha256(
                    input.jdContentVersion()
                            + "|" + segment.start()
                            + "|" + segment.end()
                            + "|" + category.name()
                            + "|" + AgentToolHashing.sha256(segment.text())
            );
            requirements.add(new JdAnalysisModels.Requirement(
                    requirementId,
                    order++,
                    category,
                    segment.text(),
                    priority(segment.text()),
                    segment.start(),
                    segment.end(),
                    segment.lineStart(),
                    segment.lineEnd(),
                    terms
            ));
        }
        JdAnalysisModels.Profile profile = new JdAnalysisModels.Profile(
                input.jdContentVersion(),
                sourceHash,
                requirements
        );
        traceabilityValidator.validateJdProfile(input, profile);
        return profile;
    }

    private JdAnalysisModels.Category category(String source) {
        String value = AgentTermNormalizer.normalize(source);
        // 只要同一条要求中出现明确技术栈，就把它作为技术要求处理；
        // “3 年经验”“负责开发”等修饰语本身不参与后续匹配。
        if (!AgentTermNormalizer.extractTechnicalStackTerms(source).isEmpty()) {
            return JdAnalysisModels.Category.TECHNICAL;
        }
        if (containsAny(value, "本科", "硕士", "学历", "学位", "大专", "专科")) {
            return JdAnalysisModels.Category.EDUCATION;
        }
        if (containsAny(value, "负责", "主导", "参与", "职责", "架构")) {
            return JdAnalysisModels.Category.RESPONSIBILITY;
        }
        if (containsAny(value, "经验", "年", "项目", "生产实践", "实战")) {
            return JdAnalysisModels.Category.EXPERIENCE;
        }
        return JdAnalysisModels.Category.OTHER;
    }

    private JdAnalysisModels.Priority priority(String source) {
        String value = AgentTermNormalizer.normalize(source);
        if (containsAny(value, "优先", "加分", "preferred", "nice to have")) {
            return JdAnalysisModels.Priority.PREFERRED;
        }
        if (containsAny(
                value,
                "必须",
                "要求",
                "至少",
                "熟练",
                "掌握",
                "required",
                "must"
        )) {
            return JdAnalysisModels.Priority.REQUIRED;
        }
        return JdAnalysisModels.Priority.NORMAL;
    }

    private List<String> terms(
            String source,
            JdAnalysisModels.Category category
    ) {
        if (AgentTermNormalizer.isInstructionLike(source)
                || AgentTermNormalizer.isNegatedAssertion(source)) {
            return List.of();
        }
        LinkedHashSet<String> values = new LinkedHashSet<>(
                category == JdAnalysisModels.Category.TECHNICAL
                        ? AgentTermNormalizer.extractTechnicalStackTerms(source)
                        : AgentTermNormalizer.extractTerms(source)
        );
        if (category == JdAnalysisModels.Category.EDUCATION) {
            values.add("domain:education");
        }
        if (category == JdAnalysisModels.Category.RESPONSIBILITY) {
            values.add("domain:responsibility");
        }
        return values.stream().limit(40).toList();
    }

    private boolean containsAny(String source, String... candidates) {
        String normalized = source.toLowerCase(Locale.ROOT);
        for (String candidate : candidates) {
            if (normalized.contains(candidate.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
