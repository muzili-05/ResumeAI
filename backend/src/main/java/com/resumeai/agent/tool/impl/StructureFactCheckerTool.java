package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.StructureFactCheckModels;
import org.springframework.stereotype.Component;

import java.util.List;

/** 对候选草稿执行确定性结构检查；逐事实证据绑定留给 A4。 */
@Component
public class StructureFactCheckerTool implements AgentTool<
        StructureFactCheckModels.Input,
        StructureFactCheckModels.Report> {

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.STRUCTURE_FACT_CHECKER;
    }

    @Override
    public Class<StructureFactCheckModels.Input> inputType() {
        return StructureFactCheckModels.Input.class;
    }

    @Override
    public Class<StructureFactCheckModels.Report> outputType() {
        return StructureFactCheckModels.Report.class;
    }

    @Override
    public StructureFactCheckModels.Report execute(
            AgentToolContext context,
            StructureFactCheckModels.Input input
    ) {
        if (!input.gapScore().equals(input.draft().evidenceScore())) {
            throw new AgentToolSchemaValidationException(
                    "候选草稿与差距报告分数不一致"
            );
        }
        return new StructureFactCheckModels.Report(
                true,
                List.of(
                        "scoreRange",
                        "optimizedSummary",
                        "requiredLists",
                        "resultSource",
                        "contentVersions"
                ),
                "A3 只完成结构检查；候选改写逐事实绑定与人工确认属于 A4"
        );
    }
}
