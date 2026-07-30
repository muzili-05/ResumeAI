package com.resumeai.common.security;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * JWT 签发与验签的统一配置契约。
 *
 * <p>签发器和验签器必须使用同一份配置。多实例部署时，每个实例的密钥、签发方和
 * 受众也必须完全一致，否则同一个令牌会在不同实例上得到不同的校验结果。</p>
 *
 * <p>该类故意不生成 {@code toString()}，避免密钥在调试或日志中被意外输出。</p>
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    /** Access Token 最长允许 7 天，防止误配置为超长期或计算溢出。 */
    public static final long MAX_EXPIRATION_MS = 604_800_000L;

    /** 标准 Base64 编码的 HMAC 密钥，解码后至少为 32 个随机字节。 */
    @NotBlank(message = "security.jwt.secret 必须通过 JWT_SECRET 提供")
    private String secret;

    /** Access Token 有效期，单位为毫秒。 */
    @Positive(message = "security.jwt.expiration-ms 必须大于 0")
    @Max(value = MAX_EXPIRATION_MS, message = "security.jwt.expiration-ms 不能超过 7 天")
    private long expirationMs = 86_400_000L;

    /** 允许的唯一签发方。 */
    @NotBlank(message = "security.jwt.issuer 不能为空")
    private String issuer = "resumeai-auth";

    /** 允许的目标服务受众。 */
    @NotBlank(message = "security.jwt.audience 不能为空")
    private String audience = "resumeai-services";
}
