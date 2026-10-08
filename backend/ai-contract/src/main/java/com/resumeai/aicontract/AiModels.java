package com.resumeai.aicontract;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * career-service 与 career-ai-service 共用的 AI 请求、响应和面试上下文契约。
 *
 * <p>使用不可变 {@code record} 明确接口契约，并在输入模型上通过
 * Jakarta Validation 限制空值、长度和数值范围。</p>
 */
public final class AiModels {
    private AiModels() {
    }

    /**
     * 简历结构化解析请求。
     *
     * @param resumeText 已从文件中提取的简历纯文本
     */
    public record ResumeParseRequest(
            @NotBlank
            @Size(max = 50000) String resumeText
    ) {
    }

    /**
     * 结构化简历资料。
     *
     * @param professionalSummary 职业概述
     * @param skills 技术技能
     * @param experiences 工作或项目经历
     * @param education 教育背景
     * @param highlights 可重点展示的成果
     * @param source 数据来源，例如 DEEPSEEK 或 LOCAL_DEMO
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
     * 简历与目标岗位匹配优化请求。
     *
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     */
    public record ResumeOptimizeRequest(
            @NotBlank
            @Size(max = 50000) String resumeText,
            @NotBlank
            @Size(max = 20000) String jobDescription
    ) {
    }

    /**
     * 简历匹配和优化结果。
     *
     * @param score 简历与 JD 的匹配分数
     * @param matchedSkills 已匹配的技能
     * @param missingSkills JD 要求但简历未体现的技能
     * @param optimizedSummary 优化后的职业概述
     * @param rewrittenHighlights 建议重写的项目亮点
     * @param suggestions 具体修改建议
     * @param source 数据来源
     */
    public record ResumeOptimization(
            int score,
            List<String> matchedSkills,
            List<String> missingSkills,
            String optimizedSummary,
            List<String> rewrittenHighlights,
            List<String> suggestions,
            String source,
            List<RequirementAnalysis> requirementAnalyses,
            List<EvidenceReference> evidence
    ) {
        public ResumeOptimization(
                int score,
                List<String> matchedSkills,
                List<String> missingSkills,
                String optimizedSummary,
                List<String> rewrittenHighlights,
                List<String> suggestions,
                String source
        ) {
            this(score, matchedSkills, missingSkills, optimizedSummary, rewrittenHighlights,
                    suggestions, source, List.of(), List.of());
        }
    }

    /** JD 单项要求及其可核对的子要求。 */
    public record RequirementAnalysis(
            String requirementId,
            String requirementText,
            String priority,
            String status,
            String declaredLevel,
            String reason,
            List<RequirementCriterion> criteria
    ) {
    }

    /** 一条 JD 子要求与简历证据之间的判断。 */
    public record RequirementCriterion(
            String criterionId,
            String criterionText,
            String status,
            List<String> evidenceIds,
            String closestSourceText,
            List<String> matchedTerms,
            List<String> missingTerms,
            String reason
    ) {
    }

    /** 经服务端验证、能够定位回简历原文的证据。 */
    public record EvidenceReference(
            String evidenceId,
            String sectionName,
            String sourceText,
            int sourceStart,
            int sourceEnd
    ) {
    }

    /**
     * 一轮已经完成的面试问答上下文。
     *
     * @param question 历史问题
     * @param answer 用户回答
     * @param score 该轮得分
     * @param feedback 该轮评价
     */
    public record InterviewTurnContext(
            @NotBlank
            @Size(max = 10000) String question,
            @NotBlank
            @Size(max = 10000) String answer,
            @NotNull
            @Min(0)
            @Max(100) Integer score,
            @Size(max = 10000) String feedback
    ) {
    }

    /**
     * 生成下一道模拟面试题的请求。
     *
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     * @param history 已完成的历史问答，最多二十轮
     */
    public record InterviewQuestionRequest(
            @NotBlank
            @Size(max = 50000) String resumeText,
            @NotBlank
            @Size(max = 20000) String jobDescription,
            @Valid
            @Size(max = 20)
            List<@NotNull InterviewTurnContext> history
    ) {
    }

    /**
     * AI 生成的面试问题。
     *
     * @param question 问题正文
     * @param focusArea 主要考察方向
     * @param reason 生成该题目的原因
     * @param source 数据来源
     */
    public record InterviewQuestion(String question, String focusArea, String reason, String source) {
    }

    /**
     * 面试回答评分请求。
     *
     * @param resumeText 简历纯文本
     * @param jobDescription 目标岗位描述
     * @param question 当前面试问题
     * @param answer 用户回答，至少包含十个有效文字或数字
     * @param history 当前问题之前的历史问答
     */
    public record InterviewEvaluationRequest(
            @NotBlank
            @Size(max = 50000) String resumeText,
            @NotBlank
            @Size(max = 20000) String jobDescription,
            @NotBlank
            @Size(max = 10000) String question,
            @NotBlank
            @Pattern(
                    regexp = "(?s)^(?=(?:[^\\p{L}\\p{N}]*[\\p{L}\\p{N}]){10}).*$",
                    message = "回答至少需要包含 10 个有效文字或数字"
            )
            @Size(max = 10000) String answer,
            @Valid
            @Size(max = 20)
            List<@NotNull InterviewTurnContext> history
    ) {
    }

    /**
     * 一轮面试回答的评价结果。
     *
     * @param score 回答得分，范围为 0 到 100
     * @param feedback 综合评价
     * @param strengths 回答中的优点
     * @param improvements 需要改进的内容
     * @param followUpHint 后续追问方向
     * @param source 数据来源
     */
    public record InterviewEvaluation(
            int score,
            String feedback,
            List<String> strengths,
            List<String> improvements,
            String followUpHint,
            String source
    ) {
    }
}
