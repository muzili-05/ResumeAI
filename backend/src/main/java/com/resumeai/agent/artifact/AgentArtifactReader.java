package com.resumeai.agent.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.resumeai.agent.entity.AgentArtifactEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentArtifactMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepStatus;
import com.resumeai.agent.model.AgentStepType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 只沿 Step.outputArtifactId 读取已提交检查点，避免用“最新同类型产物”偷换前置结果。
 */
@Component
@RequiredArgsConstructor
public class AgentArtifactReader {
    private final AgentStepMapper stepMapper;
    private final AgentArtifactMapper artifactMapper;
    private final AgentArtifactCodec artifactCodec;

    public VerifiedArtifact read(
            Long runId,
            int producerStepNo,
            AgentArtifactType expectedType
    ) {
        AgentStepEntity step = stepMapper.findByRunAndStepNo(runId, producerStepNo);
        if (step == null
                || !AgentStepStatus.SUCCEEDED.name().equals(step.getStatus())
                || step.getOutputArtifactId() == null) {
            throw new IllegalStateException(
                    "缺少已提交的前置步骤产物，runId=" + runId
                            + ", stepNo=" + producerStepNo
            );
        }
        AgentArtifactEntity artifact = artifactMapper.selectById(
                step.getOutputArtifactId()
        );
        if (artifact == null
                || !runId.equals(artifact.getRunId())
                || !step.getId().equals(artifact.getProducerStepId())
                || !expectedType.name().equals(artifact.getArtifactType())) {
            throw new IllegalStateException(
                    "前置步骤与 Artifact 关联不一致，stepId=" + step.getId()
            );
        }
        return new VerifiedArtifact(artifact, artifactCodec.readVerified(artifact));
    }

    /**
     * 按稳定步骤类型读取产物，避免 A3 插入 PLAN 后继续依赖 A2 的步骤号。
     */
    public VerifiedArtifact read(
            Long runId,
            AgentStepType producerStepType,
            AgentArtifactType expectedType
    ) {
        AgentStepEntity step = stepMapper.findByRunAndStepType(
                runId,
                producerStepType.name()
        );
        if (step == null
                || !AgentStepStatus.SUCCEEDED.name().equals(step.getStatus())
                || step.getOutputArtifactId() == null) {
            throw new IllegalStateException(
                    "缺少已提交的前置步骤产物，runId=" + runId
                            + ", stepType=" + producerStepType
            );
        }
        return readVerified(runId, step, expectedType);
    }

    private VerifiedArtifact readVerified(
            Long runId,
            AgentStepEntity step,
            AgentArtifactType expectedType
    ) {
        AgentArtifactEntity artifact = artifactMapper.selectById(
                step.getOutputArtifactId()
        );
        if (artifact == null
                || !runId.equals(artifact.getRunId())
                || !step.getId().equals(artifact.getProducerStepId())
                || !expectedType.name().equals(artifact.getArtifactType())) {
            throw new IllegalStateException(
                    "前置步骤与 Artifact 关联不一致，stepId=" + step.getId()
            );
        }
        return new VerifiedArtifact(artifact, artifactCodec.readVerified(artifact));
    }

    public record VerifiedArtifact(
            AgentArtifactEntity artifact,
            JsonNode content
    ) {
    }
}
