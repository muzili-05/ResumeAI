package com.resumeai.auth.controller;

import com.resumeai.auth.model.UserAccount;
import com.resumeai.auth.service.UserAccountService;
import com.resumeai.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * standalone MockMvc 不经过 Spring Security 过滤器链，未登录返回 401 的场景要在本地用 curl 验证。
 */
@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    private static final LocalDateTime REGISTERED_AT = LocalDateTime.of(2026, 12, 1, 9, 30);

    @Mock
    private UserAccountService userAccountService;

    private MockMvc mockMvc;

    private final Authentication alice = UsernamePasswordAuthenticationToken.authenticated("alice", null, List.of());

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UserController(userAccountService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnCurrentUserProfile() throws Exception {
        when(userAccountService.findByUsername("alice"))
                .thenReturn(Optional.of(new UserAccount(1L, "alice", "小李", "alice@example.com", REGISTERED_AT)));

        mockMvc.perform(get("/api/users/me").principal(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.nickname").value("小李"))
                .andExpect(jsonPath("$.data.email").value("alice@example.com"))
                .andExpect(jsonPath("$.data.createdAt").exists())
                .andExpect(jsonPath("$.data.id").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());
    }

    @Test
    void shouldUpdateNicknameForCurrentUser() throws Exception {
        when(userAccountService.updateNickname("alice", "小李"))
                .thenReturn(new UserAccount(1L, "alice", "小李", "alice@example.com", REGISTERED_AT));

        mockMvc.perform(put("/api/users/me/nickname")
                        .principal(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"  小李  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.nickname").value("小李"))
                .andExpect(jsonPath("$.data.email").value("alice@example.com"))
                .andExpect(jsonPath("$.data.createdAt").exists())
                .andExpect(jsonPath("$.data.id").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());

        // 用户身份来自登录态，不来自请求体。
        verify(userAccountService).updateNickname("alice", "小李");
    }

    @Test
    void shouldAcceptNicknameThatFitsAfterTrimming() throws Exception {
        String trimmed = "中".repeat(32);
        String padded = "  " + trimmed + "  ";
        // 只对去掉空格后的值打桩：Controller 传给 Service 的如果还带空格，桩匹配不上，mock 返回 null，测试就会失败。
        when(userAccountService.updateNickname("alice", trimmed))
                .thenReturn(new UserAccount(10L, "alice", trimmed, "alice@example.com", REGISTERED_AT));

        mockMvc.perform(put("/api/users/me/nickname")
                        .principal(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"" + padded + "\"}"))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"nickname\":\"\"}",
            "{\"nickname\":\"   \"}",
            "{}",
            "{\"nickname\":\"" + "中中中中中中中中中中中中中中中中中中中中中中中中中中中中中中中中中" + "\"}"
    })
    void shouldRejectInvalidNickname(String body) throws Exception {
        mockMvc.perform(put("/api/users/me/nickname")
                        .principal(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(userAccountService);
    }
}
