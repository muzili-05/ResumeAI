package com.resumeai.modeleval;

import java.time.Instant;
import java.util.List;

/**
 * 固定评测报告。
 *
 * @param datasetVersion 评测集版本
 * @param modelProvider 模型 Provider
 * @param modelName 模型名称
 * @param generatedAt 生成时间
 * @param totalCases 总用例数
 * @param passedCases 通过用例数
 * @param results 用例结果
 */
public record ModelEvaluationReport(
        String datasetVersion,
        String modelProvider,
        String modelName,
        Instant generatedAt,
        int totalCases,
        int passedCases,
        List<ModelEvaluationResult> results
) {
    public boolean passed() {
        return totalCases == passedCases;
    }
}
