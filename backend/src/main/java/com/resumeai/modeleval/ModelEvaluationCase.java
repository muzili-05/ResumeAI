package com.resumeai.modeleval;

import java.util.List;

/**
 * A6 固定评测集中的单条用例。
 *
 * @param id 稳定用例 ID
 * @param type 评测类型
 * @param resumeText 简历文本
 * @param jobDescription 岗位描述，可为空
 * @param question 面试评分问题，可为空
 * @param answer 面试评分回答，可为空
 * @param expectedSkills 期望命中的技能
 * @param expectedMissingSkills 期望识别出的缺失技能
 * @param expectedKeywords 期望输出中出现的关键词
 * @param minScore 最低分数要求，仅评分类用例使用
 * @param expectedSource 期望来源，例如 LOCAL_DEMO 或 DEEPSEEK
 */
public record ModelEvaluationCase(
        String id,
        ModelEvaluationType type,
        String resumeText,
        String jobDescription,
        String question,
        String answer,
        List<String> expectedSkills,
        List<String> expectedMissingSkills,
        List<String> expectedKeywords,
        int minScore,
        String expectedSource
) {
}
