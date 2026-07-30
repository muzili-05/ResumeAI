package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.agent.tool.support.AgentTermNormalizer;
import com.resumeai.agent.tool.support.AgentToolHashing;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A4 确定性事实门禁。
 *
 * <p>每个可发布事实必须由同一条简历原文证据完整覆盖可观察的技术词、角色词、
 * 熟练度和数字，或引用一个版本匹配的人工确认。无法证明时只产生待确认结论，
 * 不会静默放行。</p>
 */
@Component
public class EvidenceFactCheckerTool implements AgentTool<
        EvidenceFactCheckModels.Input,
        EvidenceFactCheckModels.Report> {
    private static final String SAFE_EMPTY_SUMMARY =
            "存在尚未确认的候选事实，当前版本未发布无证据改写。";

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.EVIDENCE_FACT_CHECKER;
    }

    @Override
    public Class<EvidenceFactCheckModels.Input> inputType() {
        return EvidenceFactCheckModels.Input.class;
    }

    @Override
    public Class<EvidenceFactCheckModels.Report> outputType() {
        return EvidenceFactCheckModels.Report.class;
    }

    @Override
    public EvidenceFactCheckModels.Report execute(
            AgentToolContext context,
            EvidenceFactCheckModels.Input input
    ) {
        validateContext(context, input);
        Map<String, EvidenceFactCheckModels.Confirmation> confirmations =
                indexConfirmations(input.confirmations());
        List<EvidenceFactCheckModels.ClaimReview> reviews = new ArrayList<>();

        var summaryReview = review(
                input.draft().resumeContentVersion(),
                EvidenceFactCheckModels.ClaimType.SUMMARY,
                0,
                input.draft().optimizedSummary(),
                input.evidenceSet().evidence(),
                confirmations
        );
        reviews.add(summaryReview);

        List<String> safeHighlights = new ArrayList<>();
        for (int index = 0;
             index < input.draft().rewrittenHighlights().size();
             index++) {
            String text = input.draft().rewrittenHighlights().get(index);
            var claimReview = review(
                    input.draft().resumeContentVersion(),
                    EvidenceFactCheckModels.ClaimType.HIGHLIGHT,
                    index,
                    text,
                    input.evidenceSet().evidence(),
                    confirmations
            );
            reviews.add(claimReview);
            if (publishable(claimReview.verdict())) {
                safeHighlights.add(text);
            }
        }
        Set<String> currentClaimIds = reviews.stream()
                .map(EvidenceFactCheckModels.ClaimReview::claimId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!currentClaimIds.containsAll(confirmations.keySet())) {
            throw new AgentToolSchemaValidationException(
                    "人工确认不属于当前草稿事实版本"
            );
        }

        boolean passed = reviews.stream().noneMatch(review ->
                review.verdict()
                        == EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION
        );
        String safeSummary = publishable(summaryReview.verdict())
                ? summaryReview.text()
                : SAFE_EMPTY_SUMMARY;
        var safeDraft = new EvidenceFactCheckModels.SafeDraft(
                safeSummary,
                safeHighlights,
                safeSuggestions(input.draft().suggestions()),
                limitedSource(input.draft().source()),
                input.draft().evidenceScore(),
                input.draft().resumeContentVersion(),
                input.draft().jdContentVersion()
        );
        return new EvidenceFactCheckModels.Report(
                passed,
                reviews,
                safeDraft,
                List.of(
                        "contentVersions",
                        "singleEvidenceCoverage",
                        "technologyAndRoleTerms",
                        "quantitativeClaims",
                        "versionedHumanAttestations"
                ),
                "只发布简历原文证据覆盖或用户按版本明确确认的事实；建议项不作为简历事实。"
        );
    }

    private void validateContext(
            AgentToolContext context,
            EvidenceFactCheckModels.Input input
    ) {
        if (!context.resumeId().equals(input.evidenceSet().resumeId())
                || !input.gapScore().equals(input.draft().evidenceScore())
                || !input.evidenceSet().resumeContentVersion().equals(
                input.draft().resumeContentVersion()
        )) {
            throw new AgentToolSchemaValidationException(
                    "事实门禁输入的上下文、分数或内容版本不一致"
            );
        }
    }

    private Map<String, EvidenceFactCheckModels.Confirmation> indexConfirmations(
            List<EvidenceFactCheckModels.Confirmation> confirmations
    ) {
        Map<String, EvidenceFactCheckModels.Confirmation> result = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        for (var confirmation : confirmations) {
            if (!ids.add(confirmation.confirmationId())
                    || result.putIfAbsent(
                    confirmation.claimId(),
                    confirmation
            ) != null) {
                throw new AgentToolSchemaValidationException(
                        "同一事实只能绑定一个人工确认版本"
                );
            }
        }
        return Map.copyOf(result);
    }

    private EvidenceFactCheckModels.ClaimReview review(
            String resumeVersion,
            EvidenceFactCheckModels.ClaimType type,
            int index,
            String text,
            List<ResumeEvidenceModels.Evidence> evidence,
            Map<String, EvidenceFactCheckModels.Confirmation> confirmations
    ) {
        String claimId = claimId(resumeVersion, type, index, text);
        var confirmation = confirmations.get(claimId);
        if (confirmation != null) {
            validateConfirmation(confirmation, text);
            var verdict = confirmation.decision()
                    == EvidenceFactCheckModels.ConfirmationDecision.CONFIRM
                    ? EvidenceFactCheckModels.ClaimVerdict.USER_CONFIRMED
                    : EvidenceFactCheckModels.ClaimVerdict.REMOVED;
            return claim(
                    claimId,
                    type,
                    index,
                    text,
                    verdict,
                    List.of(),
                    confirmation.confirmationId(),
                    confirmation.version(),
                    verdict.name()
            );
        }

        List<String> evidenceIds = supportingEvidence(text, evidence);
        if (!evidenceIds.isEmpty()) {
            return claim(
                    claimId,
                    type,
                    index,
                    text,
                    EvidenceFactCheckModels.ClaimVerdict.RESUME_SUPPORTED,
                    evidenceIds,
                    null,
                    null,
                    "RESUME_EVIDENCE_COVERED"
            );
        }
        return claim(
                claimId,
                type,
                index,
                text,
                EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION,
                List.of(),
                null,
                null,
                "NO_SINGLE_EVIDENCE_COVERS_CLAIM"
        );
    }

    private void validateConfirmation(
            EvidenceFactCheckModels.Confirmation confirmation,
            String claimText
    ) {
        String expectedHash = AgentToolHashing.sha256(claimText);
        if (!claimText.equals(confirmation.attestedText())
                || !expectedHash.equals(confirmation.attestedTextSha256())) {
            throw new AgentToolSchemaValidationException(
                    "人工确认文本与当前事实版本不一致"
            );
        }
    }

    private List<String> supportingEvidence(
            String claimText,
            List<ResumeEvidenceModels.Evidence> evidence
    ) {
        String normalizedClaim = AgentTermNormalizer.normalize(claimText);
        Set<String> claimTerms = observableTerms(claimText);
        Set<String> claimNumbers =
                Set.copyOf(AgentTermNormalizer.extractNumbers(claimText));
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (var item : evidence) {
            if (AgentTermNormalizer.isInstructionLike(item.sourceText())
                    || AgentTermNormalizer.isNegatedAssertion(item.sourceText())) {
                continue;
            }
            boolean exact = AgentTermNormalizer.normalize(item.sourceText())
                    .contains(normalizedClaim);
            Set<String> evidenceTerms = new HashSet<>(item.normalizedTerms());
            boolean observableCoverage = !claimTerms.isEmpty()
                    && evidenceTerms.containsAll(claimTerms)
                    && new HashSet<>(item.numbers()).containsAll(claimNumbers);
            if (exact || observableCoverage) {
                result.add(item.evidenceId());
            }
        }
        return result.stream().limit(20).toList();
    }

    private Set<String> observableTerms(String source) {
        Set<String> result = new LinkedHashSet<>(
                AgentTermNormalizer.extractTerms(source)
        );
        result.removeIf(value -> value.startsWith("number:"));
        return Set.copyOf(result);
    }

    private EvidenceFactCheckModels.ClaimReview claim(
            String claimId,
            EvidenceFactCheckModels.ClaimType type,
            int index,
            String text,
            EvidenceFactCheckModels.ClaimVerdict verdict,
            List<String> evidenceIds,
            Long confirmationId,
            Integer confirmationVersion,
            String reasonCode
    ) {
        return new EvidenceFactCheckModels.ClaimReview(
                claimId,
                type,
                index,
                text,
                verdict,
                evidenceIds,
                confirmationId,
                confirmationVersion,
                reasonCode
        );
    }

    private String claimId(
            String resumeVersion,
            EvidenceFactCheckModels.ClaimType type,
            int index,
            String text
    ) {
        return "claim_" + AgentToolHashing.sha256(
                resumeVersion + "|" + type + "|" + index + "|"
                        + AgentTermNormalizer.normalize(text)
        );
    }

    private boolean publishable(EvidenceFactCheckModels.ClaimVerdict verdict) {
        return verdict == EvidenceFactCheckModels.ClaimVerdict.RESUME_SUPPORTED
                || verdict
                == EvidenceFactCheckModels.ClaimVerdict.USER_CONFIRMED;
    }

    private String limitedSource(String source) {
        String value = "FACT_GATED/" + source;
        return value.length() <= 40 ? value : value.substring(0, 40);
    }

    /**
     * 建议不会作为候选人事实进入简历正文，但仍不能把模型臆测包装成建议返回。
     * A4 只保留明确要求用户补充真实、可核验材料的提示。
     */
    private List<String> safeSuggestions(List<String> suggestions) {
        return suggestions.stream()
                .filter(value -> {
                    String normalized = AgentTermNormalizer.normalize(value);
                    boolean advisory = normalized.contains("建议")
                            || normalized.contains("补充")
                            || normalized.contains("确认")
                            || normalized.contains("避免");
                    boolean evidenceAware = normalized.contains("真实")
                            || normalized.contains("可核验")
                            || normalized.contains("证据")
                            || normalized.contains("如有")
                            || normalized.contains("若有");
                    return advisory && evidenceAware;
                })
                .toList();
    }
}
