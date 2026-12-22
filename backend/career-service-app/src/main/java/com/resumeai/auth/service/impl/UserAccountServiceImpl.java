package com.resumeai.auth.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.resumeai.auth.entity.UserEntity;
import com.resumeai.auth.mapper.UserMapper;
import com.resumeai.auth.model.UserAccount;
import com.resumeai.auth.service.UserAccountService;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/**
 * UserAccountServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserAccountServiceImpl extends ServiceImpl<UserMapper, UserEntity> implements UserAccountService {

    private static final String DUMMY_PASSWORD_HASH =
            "$2a$10$92IXUNpkjO0rOQ5byMi.Ye4oKoEa3Ro9llC/.og/at2uheWG/igi.";

    private final PasswordEncoder passwordEncoder;

    /**
     * 创建新用户账户并签发访问令牌。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param password 方法调用所需的 password 参数
     *
     * @param email 方法调用所需的 email 参数
     * @return 方法执行结果
     */
    @Override
    public UserAccount register(String username, String password, String email) {

        String normalizedUsername = normalizeUsername(username);

        if (findEntity(normalizedUsername).isPresent()) {
            throw new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }

        UserEntity entity = new UserEntity();
        entity.setUsername(normalizedUsername);
        entity.setPassword(passwordEncoder.encode(password));
        entity.setEmail(normalizeEmail(email));
        entity.setCreateTime(LocalDateTime.now());

        try {
            save(entity);
        } catch (DuplicateKeyException ignored) {
            log.info("注册被拒，用户名已存在：event=user_registration_rejected reason=duplicate_username username={}", normalizedUsername);
            throw new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }

        log.info("用户注册成功：event=user_registered userId={} username={}", entity.getId(), normalizedUsername);

        return toAccount(entity);
    }

    /**
     * 执行 authenticate 对应的业务操作。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param password 方法调用所需的 password 参数
     * @return 方法执行结果
     */
    @Override
    public UserAccount authenticate(String username, String password) {
        Optional<UserEntity> found = findEntity(normalizeUsername(username));
        if (found.isEmpty()) {
            // 用户名不存在时也跑一次 BCrypt，让“用户不存在”和“密码错误”耗时相近，防止靠响应时间探测哪些用户名已注册。
            passwordEncoder.matches(password, DUMMY_PASSWORD_HASH);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        UserEntity entity = found.get();
        if (!passwordEncoder.matches(password, entity.getPassword())) {
            log.info("登录失败，用户名或密码错误：event=user_authentication_failed reason=invalid_credentials username={}", entity.getUsername());
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        log.info("登录成功：event=user_authenticated userId={} username={}", entity.getId(), entity.getUsername());
        return toAccount(entity);
    }

    /**
     * 查询符合条件的数据。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public Optional<UserAccount> findByUsername(String username) {
        if (username == null) {
            return Optional.empty();
        }

        return findEntity(normalizeUsername(username)).map(this::toAccount);
    }

    @Override
    public UserAccount updateNickname(String username, String nickname) {
        Optional<UserEntity> found = findEntity(username);
        if (found.isEmpty()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        String trimmedNickname = nickname.trim();
        UserEntity userEntity = found.get();

        userEntity.setNickname(trimmedNickname);

        updateById(userEntity);
        log.info("昵称已修改：event=user_nickname_updated userId={} username={}", userEntity.getId(), username);

        return toAccount(userEntity);
    }

    private Optional<UserEntity> findEntity(String username) {
        LambdaQueryWrapper<UserEntity> query = new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getUsername, username);
        return Optional.ofNullable(getOne(query, false));
    }

    private String normalizeUsername(String username) {

        return username.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeEmail(String email) {
        return email == null || email.isBlank()
                ? null
                : email.trim().toLowerCase(Locale.ROOT);
    }

    private UserAccount toAccount(UserEntity entity) {
        return new UserAccount(
                entity.getId(),
                entity.getUsername(),
                entity.getNickname(),
                entity.getEmail(),
                entity.getCreateTime()
        );
    }
}
