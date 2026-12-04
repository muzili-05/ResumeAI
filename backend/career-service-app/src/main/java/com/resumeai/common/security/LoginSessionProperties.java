package com.resumeai.common.security;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Redis 登录态的过期配置。
 *
 * @param idleTimeout 闲置多久后登录失效
 * @param maxLifetime 从登录算起最长多久必须重新登录
 */
@Validated
@ConfigurationProperties(prefix = "security.login-session")
public record LoginSessionProperties(@NotNull Duration idleTimeout, @NotNull Duration maxLifetime) {
}
