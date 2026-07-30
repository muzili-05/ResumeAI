package com.resumeai.agent.dto;

import com.resumeai.agent.tool.model.EvidenceFactCheckModels;

import java.time.LocalDateTime;
import java.util.List;

/** 一个归属于当前用户、绑定评估 Artifact 的事实确认项。 */
public record HumanConfirmationResponse(
        Long id,
        Long runId,
        Long stepId,
        Long assessmentArtifactId,
        String claimId,
        String claimType,
        int claimIndex,
        String claimText,
        String claimTextSha256,
        String reasonCode,
        String question,
        List<EvidenceFactCheckModels.ConfirmationDecision> options,
        String status,
        int version,
        EvidenceFactCheckModels.ConfirmationDecision decision,
        LocalDateTime answeredTime,
        LocalDateTime createTime,
        LocalDateTime updateTime
) {
    public HumanConfirmationResponse {
        options = List.copyOf(options);
    }
}
