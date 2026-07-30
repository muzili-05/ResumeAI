package com.resumeai.agent.dto;

import com.resumeai.agent.tool.model.EvidenceFactCheckModels;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 浏览器只选择既有确认项，不允许回传或覆盖 Claim 内容。
 */
public record HumanConfirmationAnswerRequest(
        @NotNull @Positive Integer confirmationVersion,
        @NotNull EvidenceFactCheckModels.ConfirmationDecision decision
) {
}
