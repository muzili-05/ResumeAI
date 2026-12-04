package com.resumeai.auth.service;

import com.resumeai.auth.model.UserAccount;

import java.util.Optional;

/**
 * 定义用户注册、登录认证和资料修改等操作。
 */
public interface UserAccountService {
    /**
     * 注册新账户并对原始密码进行安全哈希。
     *
     * @param username 用户名
     * @param password 原始密码
     * @param email 邮箱地址
     * @return 注册完成的账户
     */
    UserAccount register(String username, String password, String email);

    /**
     * 校验用户名和密码。
     *
     * @param username 用户名
     * @param password 原始密码
     * @return 认证成功的账户
     */
    UserAccount authenticate(String username, String password);

    /**
     * 根据用户名查询账户。
     *
     * @param username 用户名
     * @return 账户存在时返回账户信息
     */
    Optional<UserAccount> findByUsername(String username);

    /**
     * 根据用户名修改显示名称
     * @param username 用户名
     * @param nickname 显示名
     * @return 更新后的账户信息
     */
    UserAccount updateNickname(String username, String nickname);
}
