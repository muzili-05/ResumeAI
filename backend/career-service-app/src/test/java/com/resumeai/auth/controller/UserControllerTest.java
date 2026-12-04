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

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.verify;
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
        // TODO(子任务 5，你来补)：让 /me 里调用的 Service 方法返回 alice 的账户（带昵称 "小李"）
        when(userAccountService.findByUsername("alice"))
                .thenReturn(Optional.of(new UserAccount(1L,"alice","小李","1111@qq.com")));

        mockMvc.perform(get("/api/users/me").principal(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.nickname").value("小李"))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.email").doesNotExist());

        // TODO(子任务 5，你来补)：断言 $.data.username、$.data.nickname 的值，以及 $.data.password 不存在
    }

    @Test
    void shouldUpdateNicknameForCurrentUser() throws Exception {
        // TODO(子任务 5，你来补)：让 updateNickname 返回昵称为 "小李" 的 alice 账户
        when(userAccountService.updateNickname("alice", "小李"))
                .thenReturn(new UserAccount(1L, "alice", "小李", "1111@qq.com"));

        mockMvc.perform(put("/api/users/me/nickname")
                        .principal(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"  小李  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.nickname").value("小李"))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.email").doesNotExist());

        verify(userAccountService).updateNickname("alice", "小李");
        // TODO(子任务 5，你来补)：
        //  1. 断言 $.data.nickname 是 "小李"；
        //  2. verify Service 收到的用户名是 "alice"，也就是用户身份来自 token，不来自请求体。
    }

    @Test
    void shouldAcceptNicknameThatFitsAfterTrimming() throws Exception {
        String trimmed = "中".repeat(32);
        String padded = "  " + trimmed + "  ";
        // 只对去掉空格后的值打桩：Controller 传给 Service 的如果还带空格，桩匹配不上，mock 返回 null，测试就会失败。
        when(userAccountService.updateNickname("alice", trimmed))
                .thenReturn(new UserAccount(10L, "alice", trimmed, "alice@example.com"));

        mockMvc.perform(put("/api/users/me/nickname")
                        .principal(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"" + padded + "\"}"))
                .andExpect(status().isOk());

        // 去掉首尾空格后是 32 个字符，按规则应该通过。如果这条返回 400，想想 @Size 校验的是去空格之前还是之后的值。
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
                .andExpect(status().isBadRequest());

        // TODO(子任务 5，你来补)：
        //  1. 断言 $.code 是 "VALIDATION_FAILED"；
        //  2. 断言 Service 完全没有被调用（参照 ResumeControllerTest 的 verifyNoInteractions）。
    }
}
