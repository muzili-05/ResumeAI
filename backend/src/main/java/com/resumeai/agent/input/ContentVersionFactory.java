package com.resumeai.agent.input;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.HexFormat;

/**
 * 从实际业务内容生成稳定版本，而不是把可变的数据库更新时间当作内容版本。
 *
 * <p>简历正文必须保持原样参与摘要，保证任意字符变化都会生成新版本；JD 先执行与
 * AI Job 相同的 Unicode 与空白规范化，使语义相同的输入可以复用同一个版本。</p>
 */
@Component
public class ContentVersionFactory {
    public static final String RESUME_VERSION_PREFIX = "rv_";
    public static final String JD_VERSION_PREFIX = "jdv_";

    public ContentVersion resume(String extractedText) {
        String value = requireText(extractedText, "简历正文");
        String hash = sha256(value);
        return new ContentVersion(RESUME_VERSION_PREFIX + hash, hash);
    }

    public ContentVersion jobDescription(String jobDescription) {
        String normalized = normalizeJobDescription(jobDescription);
        String hash = sha256(normalized);
        return new ContentVersion(JD_VERSION_PREFIX + hash, hash);
    }

    public String normalizeJobDescription(String value) {
        String text = requireText(value, "岗位描述");
        return Normalizer.normalize(text.trim(), Normalizer.Form.NFKC)
                .replaceAll("\\s+", " ");
    }

    public String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("JVM 无法计算 SHA-256", exception);
        }
    }

    private String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + "不能为空");
        }
        return value;
    }

    /** 同时返回带领域前缀的公开版本和不带前缀的原文摘要。 */
    public record ContentVersion(String value, String textSha256) {
    }
}
