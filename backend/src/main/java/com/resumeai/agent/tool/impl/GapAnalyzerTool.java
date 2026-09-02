package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.EvidenceTraceabilityValidator;
import com.resumeai.agent.tool.model.GapAnalysisModels;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 只根据当前 EvidenceSet 作保守匹配。
 *
 * <p>找不到证据时返回 UNKNOWN/NEED_CONFIRMATION，不把岗位要求反推为候选人事实。</p>
 */
@Component
@RequiredArgsConstructor
public class GapAnalyzerTool
        implements AgentTool<GapAnalysisModels.Input, GapAnalysisModels.GapReport> {
    private static final int MAX_EVIDENCE_REFS = 20;

    private final EvidenceTraceabilityValidator traceabilityValidator;

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.GAP_ANALYZER;
    }

    @Override
    public Class<GapAnalysisModels.Input> inputType() {
        return GapAnalysisModels.Input.class;
    }

    @Override
    public Class<GapAnalysisModels.GapReport> outputType() {
        return GapAnalysisModels.GapReport.class;
    }

    @Override
    public GapAnalysisModels.GapReport execute(
            AgentToolContext context,
            GapAnalysisModels.Input input
    ) {
        List<GapAnalysisModels.Finding> findings = input.jdProfile().requirements()
                .stream()
                .filter(requirement ->
                        requirement.category() == JdAnalysisModels.Category.TECHNICAL)
                .map(requirement -> finding(requirement, input.evidenceSet().evidence()))
                .toList();
        int matched = count(findings, GapAnalysisModels.EvidenceStatus.MATCHED);
        int partial = count(findings, GapAnalysisModels.EvidenceStatus.PARTIAL);
        int unknown = count(findings, GapAnalysisModels.EvidenceStatus.UNKNOWN);
        int total = findings.size();
        int score = total == 0
                ? 0
                : Math.round((matched * 100F + partial * 50F) / total);
        GapAnalysisModels.GapReport report = new GapAnalysisModels.GapReport(
                input.jdProfileArtifactId(),
                input.evidenceArtifactId(),
                input.jdProfile().jdContentVersion(),
                input.evidenceSet().resumeContentVersion(),
                score,
                total,
                matched,
                partial,
                unknown,
                findings
        );
        traceabilityValidator.validateGapReport(
                input.jdProfile(),
                input.evidenceSet(),
                report
        );
        return report;
    }

    private GapAnalysisModels.Finding finding(
            com.resumeai.agent.tool.model.JdAnalysisModels.Requirement requirement,
            List<ResumeEvidenceModels.Evidence> evidence
    ) {
        LinkedHashSet<String> required = new LinkedHashSet<>(
                requirement.normalizedTerms()
        );
        LinkedHashSet<String> matchedTerms = new LinkedHashSet<>();
        List<String> evidenceIds = new ArrayList<>();
        for (var item : evidence) {
            Set<String> itemTerms = new LinkedHashSet<>(item.normalizedTerms());
            boolean contributes = required.stream().anyMatch(itemTerms::contains);
            if (!contributes) {
                continue;
            }
            required.stream().filter(itemTerms::contains).forEach(matchedTerms::add);
            if (evidenceIds.size() < MAX_EVIDENCE_REFS) {
                evidenceIds.add(item.evidenceId());
            }
        }
        List<String> missingTerms = required.stream()
                .filter(term -> !matchedTerms.contains(term))
                .toList();

        if (!required.isEmpty() && missingTerms.isEmpty()) {
            return new GapAnalysisModels.Finding(
                    requirement.requirementId(),
                    requirement.text(),
                    GapAnalysisModels.EvidenceStatus.MATCHED,
                    GapAnalysisModels.FollowUpAction.NONE,
                    evidenceIds,
                    List.copyOf(matchedTerms),
                    List.of(),
                    "全部可核对要素均能追溯到当前简历原文",
                    null
            );
        }
        if (!matchedTerms.isEmpty()) {
            return new GapAnalysisModels.Finding(
                    requirement.requirementId(),
                    requirement.text(),
                    GapAnalysisModels.EvidenceStatus.PARTIAL,
                    GapAnalysisModels.FollowUpAction.NEED_CONFIRMATION,
                    evidenceIds,
                    List.copyOf(matchedTerms),
                    missingTerms,
                    "仅有部分要素能追溯到简历原文，不能推断其余要素",
                    "请补充或确认与该岗位要求相关的真实经历和缺失要素。"
            );
        }
        return new GapAnalysisModels.Finding(
                requirement.requirementId(),
                requirement.text(),
                GapAnalysisModels.EvidenceStatus.UNKNOWN,
                GapAnalysisModels.FollowUpAction.NEED_CONFIRMATION,
                List.of(),
                List.of(),
                List.copyOf(required),
                "当前简历中未找到可引用证据，不能判断候选人是否具备该能力",
                "当前简历未体现该要求，请补充真实经历或确认暂不具备。"
        );
    }

    private int count(
            List<GapAnalysisModels.Finding> findings,
            GapAnalysisModels.EvidenceStatus status
    ) {
        return Math.toIntExact(findings.stream()
                .filter(item -> item.status() == status)
                .count());
    }
}
