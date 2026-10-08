package com.resumeai.modeleval;

import java.util.List;

/**
 * 单条评测结果。
 *
 * @param caseId 用例 ID
 * @param passed 是否通过
 * @param actualSource 实际来源
 * @param checks 执行过的检查项
 * @param failures 失败原因
 */
public record ModelEvaluationResult(
        String caseId,
        boolean passed,
        String actualSource,
        List<String> checks,
        List<String> failures
) {
}
