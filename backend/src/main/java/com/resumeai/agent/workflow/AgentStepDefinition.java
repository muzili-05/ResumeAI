package com.resumeai.agent.workflow;

import com.resumeai.agent.model.AgentArtifactType;
import com.resumeai.agent.model.AgentStepType;
import com.resumeai.agent.tool.AgentToolContract;

/**
 * 固定工作流中的一步。
 *
 * @param stepNo 从 1 开始的稳定序号
 * @param stepType 步骤业务类型
 * @param artifactType 成功时生成的不可变产物类型
 * @param inputSummary 可安全展示的输入说明，不包含原始简历或完整 JD
 * @param toolContract A2 强类型工具契约；普通工作流步骤为空
 */
public record AgentStepDefinition(
        int stepNo,
        AgentStepType stepType,
        AgentArtifactType artifactType,
        String inputSummary,
        AgentToolContract toolContract
) {
}
