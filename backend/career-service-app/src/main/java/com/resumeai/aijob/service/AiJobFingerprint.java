package com.resumeai.aijob.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.HexFormat;

/**
 * 为语义相同的 AI 请求生成稳定指纹。
 */
@Component
public class AiJobFingerprint {

    public String resumeOptimization(
            Long resumeId,
            String resumeContentVersion,
            String jobDescription,
            String promptVersion,
            String modelName,
            String workflowVersion
    ) {
        String normalizedJd = normalizeJobDescription(jobDescription);
        String source = String.join(
                "\n",
                String.valueOf(resumeId),
                requireContentVersion(resumeContentVersion),
                normalizedJd,
                promptVersion,
                modelName,
                workflowVersion
        );
        return sha256(source);
    }

    /**
     * 兼容 A1 的时间版本入口。A2 新建任务必须使用内容版本重载。
     */
    public String resumeOptimization(
            Long resumeId,
            LocalDateTime resumeVersion,
            String jobDescription,
            String promptVersion,
            String modelName,
            String workflowVersion
    ) {
        String normalizedJd = normalizeJobDescription(jobDescription);
        String source = String.join(
                "\n",
                String.valueOf(resumeId),
                resumeVersion.toString(),
                normalizedJd,
                promptVersion,
                modelName,
                workflowVersion
        );
        return sha256(source);
    }

    /**
     * 保留给旧调用者的兼容入口；新 Agent 请求必须显式传入 workflowVersion。
     */
    public String resumeOptimization(
            Long resumeId,
            LocalDateTime resumeVersion,
            String jobDescription,
            String promptVersion,
            String modelName
    ) {
        return resumeOptimization(
                resumeId,
                resumeVersion,
                jobDescription,
                promptVersion,
                modelName,
                "legacy-direct-v0"
        );
    }

    public String normalizeJobDescription(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
                .replaceAll("\\s+", " ");
    }

    /** 为内容不变的简历生成稳定版本，避免仅更新时间变化造成重复任务。 */
    public String resumeContentVersion(String resumeText) {
        return "rv_" + sha256(resumeText == null ? "" : resumeText);
    }

    private String requireContentVersion(String value) {
        if (value == null || !value.matches("rv_[0-9a-f]{64}")) {
            throw new IllegalArgumentException("简历内容版本格式不正确");
        }
        return value;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception exception) {
            throw new IllegalStateException("无法生成 AI 请求指纹", exception);
        }
    }
}
