package com.resumeai.agent.tool;

import com.resumeai.agent.tool.model.GapAnalysisModels;
import com.resumeai.agent.tool.model.JdAnalysisModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentToolHashing;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** JSON Schema 无法表达的跨产物与原文位置约束。 */
@Component
public class EvidenceTraceabilityValidator {

    public void validateJdProfile(
            JdAnalysisModels.Input input,
            JdAnalysisModels.Profile profile
    ) {
        require(input.jdContentVersion().equals(profile.jdContentVersion()),
                "JD 内容版本不一致");
        require(AgentToolHashing.sha256(input.jobDescription())
                        .equals(profile.sourceSha256()),
                "JD 内容哈希不一致");
        Set<String> ids = new HashSet<>();
        for (var requirement : profile.requirements()) {
            validateRange(
                    input.jobDescription(),
                    requirement.sourceStart(),
                    requirement.sourceEnd(),
                    requirement.text(),
                    "JD 条目"
            );
            require(ids.add(requirement.requirementId()), "JD requirementId 重复");
            String expected = "jdr_" + AgentToolHashing.sha256(
                    profile.jdContentVersion()
                            + "|" + requirement.sourceStart()
                            + "|" + requirement.sourceEnd()
                            + "|" + requirement.category().name()
                            + "|" + AgentToolHashing.sha256(requirement.text())
            );
            require(expected.equals(requirement.requirementId()),
                    "JD requirementId 不是服务端稳定标识");
        }
    }

    public void validateEvidenceSet(
            ResumeEvidenceModels.Input input,
            ResumeEvidenceModels.EvidenceSet evidenceSet
    ) {
        require(input.resumeId().equals(evidenceSet.resumeId()), "证据简历编号不一致");
        require(input.resumeContentVersion().equals(evidenceSet.resumeContentVersion()),
                "证据简历内容版本不一致");
        require(input.sourceSha256().equals(evidenceSet.sourceSha256()),
                "证据简历哈希不一致");
        require(AgentToolHashing.sha256(input.resumeText()).equals(input.sourceSha256()),
                "证据输入哈希无法对应原文");
        Set<String> ids = new HashSet<>();
        for (var evidence : evidenceSet.evidence()) {
            validateRange(
                    input.resumeText(),
                    evidence.sourceStart(),
                    evidence.sourceEnd(),
                    evidence.sourceText(),
                    "简历证据"
            );
            require(AgentToolHashing.sha256(evidence.sourceText())
                            .equals(evidence.sourceTextSha256()),
                    "证据片段哈希不一致");
            require(ids.add(evidence.evidenceId()), "evidenceId 重复");
            String expected = "ev_" + AgentToolHashing.sha256(
                    evidenceSet.resumeId()
                            + "|" + evidenceSet.resumeContentVersion()
                            + "|" + evidence.sourceStart()
                            + "|" + evidence.sourceEnd()
                            + "|" + evidence.sourceTextSha256()
            );
            require(expected.equals(evidence.evidenceId()),
                    "evidenceId 不是服务端稳定标识");
        }
    }

    public void validateGapReport(
            JdAnalysisModels.Profile profile,
            ResumeEvidenceModels.EvidenceSet evidenceSet,
            GapAnalysisModels.GapReport report
    ) {
        require(profile.jdContentVersion().equals(report.jdContentVersion()),
                "差距报告 JD 版本不一致");
        require(evidenceSet.resumeContentVersion().equals(report.resumeContentVersion()),
                "差距报告简历版本不一致");
        var technicalRequirements = profile.requirements().stream()
                .filter(item -> item.category() == JdAnalysisModels.Category.TECHNICAL)
                .toList();
        require(report.totalRequirements() == technicalRequirements.size(),
                "差距报告未覆盖全部技术栈条目");
        require(report.findings().size() == technicalRequirements.size(),
                "每个技术栈条目必须恰好有一个判断");

        Map<String, JdAnalysisModels.Requirement> requirements = new HashMap<>();
        technicalRequirements.forEach(item ->
                require(requirements.put(item.requirementId(), item) == null,
                        "JD requirementId 重复"));
        Map<String, ResumeEvidenceModels.Evidence> evidenceById = new HashMap<>();
        evidenceSet.evidence().forEach(item ->
                require(evidenceById.put(item.evidenceId(), item) == null,
                        "evidenceId 重复"));

        Set<String> findingIds = new HashSet<>();
        int matched = 0;
        int partial = 0;
        int unknown = 0;
        for (var finding : report.findings()) {
            var requirement = requirements.get(finding.requirementId());
            require(requirement != null, "差距报告引用未知 JD 条目");
            require(requirement.text().equals(finding.requirementText()),
                    "差距报告改变了 JD 原文");
            require(findingIds.add(finding.requirementId()),
                    "同一 JD 条目存在多个判断");
            require(new HashSet<>(finding.evidenceIds()).size()
                            == finding.evidenceIds().size(),
                    "差距报告重复引用同一证据");
            Set<String> availableTerms = new LinkedHashSet<>();
            for (String evidenceId : finding.evidenceIds()) {
                var evidence = evidenceById.get(evidenceId);
                require(evidence != null, "差距报告引用未知证据");
                availableTerms.addAll(evidence.normalizedTerms());
            }
            require(availableTerms.containsAll(finding.matchedTerms()),
                    "差距报告包含证据原文中不存在的匹配要素");
            switch (finding.status()) {
                case MATCHED -> {
                    matched++;
                    require(!finding.evidenceIds().isEmpty(), "MATCHED 必须引用证据");
                    require(finding.missingTerms().isEmpty(), "MATCHED 不能存在缺失要素");
                    require(finding.action() == GapAnalysisModels.FollowUpAction.NONE,
                            "MATCHED 不应请求确认");
                    require(finding.confirmationQuestion() == null,
                            "MATCHED 不应生成确认问题");
                }
                case PARTIAL -> {
                    partial++;
                    require(!finding.evidenceIds().isEmpty(), "PARTIAL 必须引用已有证据");
                    require(!finding.missingTerms().isEmpty(), "PARTIAL 必须说明缺失要素");
                    require(finding.action()
                                    == GapAnalysisModels.FollowUpAction.NEED_CONFIRMATION,
                            "PARTIAL 必须标记待确认");
                    require(notBlank(finding.confirmationQuestion()),
                            "PARTIAL 必须生成确认问题");
                }
                case UNKNOWN -> {
                    unknown++;
                    require(finding.evidenceIds().isEmpty(),
                            "UNKNOWN 不能引用已确认候选人事实");
                    require(finding.matchedTerms().isEmpty(),
                            "UNKNOWN 不能声称存在匹配要素");
                    require(finding.action()
                                    == GapAnalysisModels.FollowUpAction.NEED_CONFIRMATION,
                            "UNKNOWN 必须标记待确认");
                    require(notBlank(finding.confirmationQuestion()),
                            "UNKNOWN 必须生成确认问题");
                }
            }
        }
        require(findingIds.equals(requirements.keySet()), "差距报告存在遗漏或多余判断");
        require(matched == report.matchedCount(), "MATCHED 统计不一致");
        require(partial == report.partialCount(), "PARTIAL 统计不一致");
        require(unknown == report.unknownCount(), "UNKNOWN 统计不一致");
        int expectedScore = report.totalRequirements() == 0
                ? 0
                : Math.round(
                        (matched * 100F + partial * 50F)
                                / report.totalRequirements()
                );
        require(expectedScore == report.score(), "差距报告分数计算不一致");
    }

    private void validateRange(
            String source,
            int start,
            int end,
            String expected,
            String label
    ) {
        require(start >= 0 && end > start && end <= source.length(),
                label + "原文位置越界");
        require(source.substring(start, end).equals(expected),
                label + "与原文位置不一致");
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
