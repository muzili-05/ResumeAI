package com.resumeai.auth.model;

/**
 * UserAccount 封装对应模块的数据或业务职责。
 */
public record UserAccount(Long id, String username, String nickname, String email) {
}
