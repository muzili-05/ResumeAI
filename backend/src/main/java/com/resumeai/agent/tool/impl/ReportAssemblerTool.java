package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.ReportAssemblyModels;
import org.springframework.stereotype.Component;

/** 只做确定性字段组装，不再次调用模型或创造新事实。 */
@Component
public class ReportAssemblerTool implements AgentTool<
        ReportAssemblyModels.Input,
        ReportAssemblyModels.Report> {

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.REPORT_ASSEMBLER;
    }

    @Override
    public Class<ReportAssemblyModels.Input> inputType() {
        return ReportAssemblyModels.Input.class;
    }

    @Override
    public Class<ReportAssemblyModels.Report> outputType() {
        return ReportAssemblyModels.Report.class;
    }

    @Override
    public ReportAssemblyModels.Report execute(
            AgentToolContext context,
            ReportAssemblyModels.Input input
    ) {
        if (!Boolean.TRUE.equals(input.factCheck().passed())) {
            throw new AgentToolSchemaValidationException(
                    "结构检查未通过，不能组装最终报告"
            );
        }
        if (!input.score().equals(input.draft().evidenceScore())) {
            throw new AgentToolSchemaValidationException(
                    "候选草稿与最终报告分数不一致"
            );
        }
        return new ReportAssemblyModels.Report(
                input.score(),
                input.matchedRequirements(),
                input.unconfirmedRequirements(),
                input.draft().optimizedSummary(),
                input.draft().rewrittenHighlights(),
                input.draft().suggestions(),
                input.draft().source()
        );
    }
}
