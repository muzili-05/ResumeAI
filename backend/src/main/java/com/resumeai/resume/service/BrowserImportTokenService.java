package com.resumeai.resume.service;

import com.resumeai.resume.model.BrowserImportToken;

import java.util.Optional;

/**
 * BrowserImportTokenService 定义对应领域对外暴露的业务能力。
 */
public interface BrowserImportTokenService {
    /**
     * 为当前用户签发短时浏览器导入令牌。
     *
     * @param username 当前用户名
     * @return 原始令牌及过期时间
     */
    BrowserImportToken issue(String username);

    /**
     * 校验导入令牌并解析令牌所属用户。
     *
     * @param rawToken 浏览器脚本提交的原始令牌
     * @return 令牌有效时返回用户名
     */
    Optional<String> resolveUsername(String rawToken);
}
