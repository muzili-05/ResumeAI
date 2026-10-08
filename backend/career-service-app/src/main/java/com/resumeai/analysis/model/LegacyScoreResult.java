package com.resumeai.analysis.model;

import java.util.List;

/**
 * 兼容旧版评分页面的精简返回对象；只属于公共 API，不进入内部 AI 契约。
 *
 * @param score 匹配分数
 * @param matchedSkills 已匹配技能
 * @param missingSkills 缺失技能
 * @param suggestions 优化建议
 */
public record LegacyScoreResult(
        int score,
        List<String> matchedSkills,
        List<String> missingSkills,
        List<String> suggestions
) {
}
