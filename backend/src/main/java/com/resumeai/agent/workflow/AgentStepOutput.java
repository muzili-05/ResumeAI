package com.resumeai.agent.workflow;

import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.tool.model.ResumeEvidenceModels;
import com.resumeai.analysisclient.AnalysisModels;

import java.util.List;

/**
 * 单个步骤的内存输出；只有检查点事务提交后才成为可信状态。
 *
 * @param artifactType 产物类型
 * @param artifactContent 将持久化的 JSON 对象
 * @param outputSummary 可安全展示的短摘要
 * @param finalResult 仅最后一步携带的兼容 AI Job 结果
 * @param evidenceAnchors 仅证据提取步骤携带、由检查点事务落库的原文锚点
 * @param toolCallId A3 业务节点对应的 RUNNING 调用；成功检查点会原子完成它
 * @param toolCallLatencyMs 工具本身耗时，不包含输入绑定与检查点事务
 * @param toolResultSource 安全结果来源枚举，不包含模型原始响应
 */
public record AgentStepOutput(
        AgentArtifactType artifactType,
        Object artifactContent,
        String outputSummary,
        AnalysisModels.ResumeOptimization finalResult,
        List<ResumeEvidenceModels.Evidence> evidenceAnchors,
        Long toolCallId,
        Long toolCallLatencyMs,
        String toolResultSource,
        boolean waitingHuman
) {
    public AgentStepOutput {
        evidenceAnchors = evidenceAnchors == null
                ? List.of()
                : List.copyOf(evidenceAnchors);
    }

    public static AgentStepOutput checkpoint(
            AgentArtifactType type,
            Object content,
            String summary
    ) {
        return new AgentStepOutput(
                type, content, summary, null, List.of(), null, null, null, false
        );
    }

    public static AgentStepOutput checkpointWithEvidence(
            AgentArtifactType type,
            Object content,
            String summary,
            List<ResumeEvidenceModels.Evidence> evidence
    ) {
        return new AgentStepOutput(
                type,
                content,
                summary,
                null,
                evidence,
                null,
                null,
                null,
                false
        );
    }

    public static AgentStepOutput finalReport(
            AgentArtifactType type,
            AnalysisModels.ResumeOptimization result,
            String summary
    ) {
        return new AgentStepOutput(
                type,
                result,
                summary,
                result,
                List.of(),
                null,
                null,
                null,
                false
        );
    }

    public static AgentStepOutput finalReport(
            AgentArtifactType type,
            Object artifactContent,
            AnalysisModels.ResumeOptimization result,
            String summary
    ) {
        return new AgentStepOutput(
                type,
                artifactContent,
                summary,
                result,
                List.of(),
                null,
                null,
                null,
                false
        );
    }

    public static AgentStepOutput waitingForHuman(
            AgentArtifactType type,
            Object content,
            String summary
    ) {
        return new AgentStepOutput(
                type,
                content,
                summary,
                null,
                List.of(),
                null,
                null,
                null,
                true
        );
    }

    public AgentStepOutput withToolCall(
            Long callId,
            long latencyMs,
            String resultSource
    ) {
        if (callId == null || callId <= 0 || latencyMs < 0) {
            throw new IllegalArgumentException("工具调用审计元数据格式不正确");
        }
        return new AgentStepOutput(
                artifactType,
                artifactContent,
                outputSummary,
                finalResult,
                evidenceAnchors,
                callId,
                latencyMs,
                resultSource,
                waitingHuman
        );
    }
}
