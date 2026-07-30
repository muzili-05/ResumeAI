package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import com.resumeai.agent.tool.model.FactGatedReportModels;
import org.springframework.stereotype.Component;

/** A4 最终组装器，只能消费事实门禁产生的安全草稿。 */
@Component
public class FactGatedReportAssemblerTool implements AgentTool<
        FactGatedReportModels.Input,
        FactGatedReportModels.Report> {

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER;
    }

    @Override
    public Class<FactGatedReportModels.Input> inputType() {
        return FactGatedReportModels.Input.class;
    }

    @Override
    public Class<FactGatedReportModels.Report> outputType() {
        return FactGatedReportModels.Report.class;
    }

    @Override
    public FactGatedReportModels.Report execute(
            AgentToolContext context,
            FactGatedReportModels.Input input
    ) {
        if (!Boolean.TRUE.equals(input.factCheck().passed())
                || input.factCheck().claimReviews().stream().anyMatch(review ->
                review.verdict()
                        == EvidenceFactCheckModels.ClaimVerdict.NEEDS_CONFIRMATION
        )) {
            throw new AgentToolSchemaValidationException(
                    "仍有待确认事实，不能组装最终报告"
            );
        }
        var safe = input.factCheck().safeDraft();
        return new FactGatedReportModels.Report(
                safe.evidenceScore(),
                input.matchedRequirements(),
                input.unconfirmedRequirements(),
                safe.optimizedSummary(),
                safe.rewrittenHighlights(),
                safe.suggestions(),
                safe.source(),
                input.factCheck().claimReviews()
        );
    }
}
