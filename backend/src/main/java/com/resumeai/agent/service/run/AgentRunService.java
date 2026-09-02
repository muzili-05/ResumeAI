package com.resumeai.agent.service.run;

import com.resumeai.agent.dto.AgentArtifactResponse;
import com.resumeai.agent.dto.AgentRunDetailResponse;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.aijob.entity.AiJobEntity;

/**
 * Agent Run 的创建、归属查询、取消和人工重试准备能力。
 */
public interface AgentRunService {

    /** 为一个 AI Job 幂等创建 Run 和固定七步。 */
    AgentRunEntity ensureCreated(AiJobEntity job);

    /**
     * 创建新 Run 时同时校验 HTTP 请求计算指纹时看到的简历内容版本，避免两次读取
     * 之间正文变化却冻结了另一份内容。
     */
    AgentRunEntity ensureCreated(
            AiJobEntity job,
            String expectedResumeContentVersion
    );

    Long findRunIdByAiJobId(Long aiJobId);

    AgentRunDetailResponse detail(Long runId, String username);

    AgentArtifactResponse artifact(Long runId, Long artifactId, String username);

    AgentRunDetailResponse cancel(Long runId, String username);

    /** 将一个失败 Run 的唯一失败步骤恢复为 PENDING。 */
    AgentRunEntity resetFailedByJob(Long aiJobId);
}
