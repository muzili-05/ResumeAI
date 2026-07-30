package com.resumeai.modeleval;

import java.util.List;

/**
 * 固定评测集版本。
 *
 * @param datasetVersion 评测集版本
 * @param modelProvider 本次评测预期 Provider
 * @param modelName 本次评测记录模型名称
 * @param cases 用例列表
 */
public record ModelEvaluationDataset(
        String datasetVersion,
        String modelProvider,
        String modelName,
        List<ModelEvaluationCase> cases
) {
}
