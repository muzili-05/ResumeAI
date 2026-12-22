package com.resumeai.auth.service.impl;

import com.resumeai.auth.entity.UserEntity;
import com.resumeai.auth.mapper.UserMapper;
import com.resumeai.auth.model.UserAccount;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserAccountServiceImplTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    private UserAccountServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new UserAccountServiceImpl(passwordEncoder);
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
    }

    @Test
    void shouldRegisterNormalizedUserWithoutExposingPassword() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(null);
        when(passwordEncoder.encode("secret123")).thenReturn("encoded-password");
        when(userMapper.insert(any(UserEntity.class))).thenAnswer(invocation -> {
            UserEntity entity = invocation.getArgument(0);
            entity.setId(10L);
            return 1;
        });

        UserAccount account = service.register(" Alice ", "secret123", " Alice@Example.COM ");

        assertThat(account.id()).isEqualTo(10L);
        assertThat(account.username()).isEqualTo("alice");
        assertThat(account.email()).isEqualTo("alice@example.com");
        assertThat(account.toString()).doesNotContain("encoded-password");

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(captor.capture());
        assertThat(captor.getValue().getPassword()).isEqualTo("encoded-password");
    }

    @Test
    void shouldReturnConflictWhenUsernameAlreadyExists() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(user("alice", "encoded"));

        assertThatThrownBy(() -> service.register("Alice", "secret123", null))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.USERNAME_ALREADY_EXISTS)
                );
    }

    @Test
    void shouldConvertDuplicateInsertRaceToConflict() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(null);
        when(passwordEncoder.encode("secret123")).thenReturn("encoded-password");
        when(userMapper.insert(any(UserEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate username"));

        assertThatThrownBy(() -> service.register("Alice", "secret123", null))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.USERNAME_ALREADY_EXISTS)
                );
    }

    @Test
    void shouldAuthenticateWithoutReturningPassword() {
        when(userMapper.selectOne(any(), eq(false)))
                .thenReturn(user("alice", "encoded-password"));
        when(passwordEncoder.matches("secret123", "encoded-password")).thenReturn(true);

        UserAccount account = service.authenticate(" Alice ", "secret123");

        assertThat(account.username()).isEqualTo("alice");
        assertThat(account.toString()).doesNotContain("encoded-password");
    }

    @Test
    void shouldReturnUnauthorizedForWrongPassword() {
        when(userMapper.selectOne(any(), eq(false)))
                .thenReturn(user("alice", "encoded-password"));
        when(passwordEncoder.matches("wrong-password", "encoded-password")).thenReturn(false);

        assertThatThrownBy(() -> service.authenticate("alice", "wrong-password"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS)
                );
    }

    @Test
    void shouldReturnUnauthorizedForUnknownUser() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(null);

        assertThatThrownBy(() -> service.authenticate("missing-user", "secret123"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS)
                );
        verify(passwordEncoder).matches(eq("secret123"), anyString());
    }

    @Test
    void shouldSaveTrimmedNicknameForCurrentUser() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(user("alice", "encoded-password"));

        UserAccount account = service.updateNickname("alice", "  小李  ");

        assertThat(account.nickname()).isEqualTo("小李");
        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).updateById(captor.capture());
        assertThat(captor.getValue().getNickname()).isEqualTo("小李");
    }

    @Test
    void shouldRejectNicknameUpdateForUnknownUser() {
        when(userMapper.selectOne(any(), eq(false))).thenReturn(null);

        assertThatThrownBy(() -> service.updateNickname("ghost", "小李"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED)
                );
    }

    private UserEntity user(String username, String encodedPassword) {
        UserEntity entity = new UserEntity();
        entity.setId(10L);
        entity.setUsername(username);
        entity.setPassword(encodedPassword);
        entity.setEmail(username + "@example.com");
        return entity;
    }
}
