package com.resumeai.resume.model;

import java.time.Instant;

/**
 * BrowserImportToken 封装对应模块的数据或业务职责。
 */
public record BrowserImportToken(String token, Instant expiresAt) {
}
