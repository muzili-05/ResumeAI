package com.resumeai.jobapplication.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 投递状态，只能按“已投 → 面试 → 结束”每次前进一步。 */
@Getter
@RequiredArgsConstructor
public enum JobApplicationStatus {
    APPLIED(null),
    INTERVIEW(APPLIED),
    FINISHED(INTERVIEW);

    /** 变更到本状态之前必须处于的状态，起始状态为空。 */
    private final JobApplicationStatus previous;
}
