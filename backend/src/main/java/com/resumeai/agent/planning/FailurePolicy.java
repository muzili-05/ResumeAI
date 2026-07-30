package com.resumeai.agent.planning;

/** A3 只允许有限重试后失败，不能由候选计划生成任意失败跳转。 */
public enum FailurePolicy {
    RETRY_THEN_FAIL
}
