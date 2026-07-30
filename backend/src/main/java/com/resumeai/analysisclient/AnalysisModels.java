package com.resumeai.analysisclient;

import java.util.List;

/**
 * AnalysisModels 集中定义模块间调用使用的数据模型。
 */
public final class AnalysisModels {
    private AnalysisModels() {
    }

    /** @param resumeText 已提取的简历纯文本 */
    public record ResumeParseRequest(String resumeText) {
    }

    /**
     * @param professionalSummary 职业概述
     * @param skills 技能列表
     * @param experiences 经历列表
     * @param education 教育背景
     * @param highlights 简历亮点
     * @param source 分析来源
     */
    public record ResumeProfile(
            String professionalSummary,
            List<String> skills,
            List<String> experiences,
            List<String> education,
            List<String> highlights,
            String source
    ) {
    }

    /**
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     */
    public record ResumeOptimizeRequest(String resumeText, String jobDescription) {
    }

    /**
     * @param score 匹配分数
     * @param matchedSkills 匹配技能
     * @param missingSkills 缺失技能
     * @param optimizedSummary 优化概述
     * @param rewrittenHighlights 重写亮点
     * @param suggestions 修改建议
     * @param source 分析来源
     */
    public record ResumeOptimization(
            int score,
            List<String> matchedSkills,
            List<String> missingSkills,
            String optimizedSummary,
            List<String> rewrittenHighlights,
            List<String> suggestions,
            String source
    ) {
    }
}
