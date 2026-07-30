package com.resumeai.resume.cache;

import com.resumeai.resume.config.ResumeCacheProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;

/**
 * ResumeCacheKeyFactory 封装对应模块的数据或业务职责。
 */
@Component
@RequiredArgsConstructor
public class ResumeCacheKeyFactory {
    private final ResumeCacheProperties properties;

    /**
     * 执行 detailKey 对应的业务操作。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     * @return 方法执行结果
     */
    public String detailKey(String username, Long resumeId) {
        return basePrefix() + ":detail:" + sha256(username) + ":" + resumeId;
    }

    /**
     * 执行 optimizationKey 对应的业务操作。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param resumeId 方法调用所需的 resumeId 参数
     *
     * @param resumeUpdatedAt 方法调用所需的 resumeUpdatedAt 参数
     *
     * @param jobDescription 方法调用所需的 jobDescription 参数
     * @return 方法执行结果
     */
    public String optimizationKey(
            String username,
            Long resumeId,
            LocalDateTime resumeUpdatedAt,
            String jobDescription
    ) {
        String version = resumeUpdatedAt == null ? "0" : sha256(resumeUpdatedAt.toString());
        return basePrefix()
                + ":optimization:"
                + sha256(username)
                + ":"
                + resumeId
                + ":"
                + version
                + ":"
                + sha256(normalizeJobDescription(jobDescription));
    }

    String normalizeJobDescription(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ");
    }

    private String basePrefix() {
        return properties.getKeyPrefix() + ":" + properties.getSchemaVersion();
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }
}
