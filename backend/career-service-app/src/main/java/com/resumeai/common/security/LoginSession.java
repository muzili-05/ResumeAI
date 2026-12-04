package com.resumeai.common.security;

/**
 * 一次登录：username 是登录用户，sid 是登录编号，同一次登录里刷新出来的访问令牌 sid 都相同。
 */
public record LoginSession(String username, String sid) {
}
