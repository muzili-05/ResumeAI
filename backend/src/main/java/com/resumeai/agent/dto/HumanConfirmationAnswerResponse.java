package com.resumeai.agent.dto;

/** 回答结果；runResumed 只表示本次请求完成了最后一个确认并触发恢复。 */
public record HumanConfirmationAnswerResponse(
        HumanConfirmationResponse confirmation,
        String runStatus,
        boolean runResumed
) {
}
