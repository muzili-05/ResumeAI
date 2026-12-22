package com.resumeai.auth.model;

import java.time.LocalDateTime;

/**
 * UserAccount 封装对应模块的数据或业务职责。
 */
public record UserAccount(Long id, String username, String nickname, String email, LocalDateTime createTime) {
}
