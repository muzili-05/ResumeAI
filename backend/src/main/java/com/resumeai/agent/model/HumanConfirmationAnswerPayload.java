package com.resumeai.agent.model;

import com.resumeai.agent.tool.model.EvidenceFactCheckModels;

/**
 * 服务端写入 answer_json 的审计快照。
 *
 * <p>原文和哈希从已锁定的确认行复制，不能采用浏览器提交值。</p>
 */
public record HumanConfirmationAnswerPayload(
        Integer submittedVersion,
        EvidenceFactCheckModels.ConfirmationDecision decision,
        String claimId,
        String attestedText,
        String attestedTextSha256
) {
}
