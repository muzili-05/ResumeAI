package com.resumeai.agent.dto;

import java.util.List;

/** Run 当前确认状态和逐 Claim 列表。 */
public record HumanConfirmationListResponse(
        Long runId,
        String runStatus,
        List<HumanConfirmationResponse> confirmations
) {
    public HumanConfirmationListResponse {
        confirmations = List.copyOf(confirmations);
    }
}
