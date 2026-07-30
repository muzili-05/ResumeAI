package com.resumeai.agent.tool.impl;

import com.resumeai.agent.tool.AgentTool;
import com.resumeai.agent.tool.AgentToolContext;
import com.resumeai.agent.tool.AgentToolContract;
import com.resumeai.agent.tool.AgentToolContracts;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.model.ResumeDraftModels;
import com.resumeai.resume.service.ResumeAnalysisService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 复用现有模型能力生成候选草稿。
 *
 * <p>本工具只把真实模型调用纳入 A3 白名单和审计边界，不宣称候选文案已通过事实门禁。</p>
 */
@Component
@RequiredArgsConstructor
public class ResumeDraftGeneratorTool
        implements AgentTool<ResumeDraftModels.Input, ResumeDraftModels.Draft> {
    private final ResumeAnalysisService analysisService;

    @Override
    public AgentToolContract contract() {
        return AgentToolContracts.RESUME_DRAFT_GENERATOR;
    }

    @Override
    public Class<ResumeDraftModels.Input> inputType() {
        return ResumeDraftModels.Input.class;
    }

    @Override
    public Class<ResumeDraftModels.Draft> outputType() {
        return ResumeDraftModels.Draft.class;
    }

    @Override
    public ResumeDraftModels.Draft execute(
            AgentToolContext context,
            ResumeDraftModels.Input input
    ) {
        if (!context.resumeId().equals(input.resumeId())) {
            throw new AgentToolSchemaValidationException(
                    "候选草稿输入不属于当前工具上下文"
            );
        }
        var candidate = analysisService.optimize(
                input.resumeId(),
                input.jobDescription(),
                context.ownerUsername()
        );
        if (candidate == null) {
            throw new IllegalStateException("候选草稿生成结果为空");
        }
        return new ResumeDraftModels.Draft(
                candidate.optimizedSummary(),
                safeList(candidate.rewrittenHighlights()),
                safeList(candidate.suggestions()),
                candidate.source(),
                input.evidenceScore(),
                input.resumeContentVersion(),
                input.jdContentVersion()
        );
    }

    private List<String> safeList(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
