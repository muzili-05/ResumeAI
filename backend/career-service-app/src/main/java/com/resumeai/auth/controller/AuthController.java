package com.resumeai.auth.controller;

import com.resumeai.auth.dto.AuthResponse;
import com.resumeai.auth.dto.LoginRequest;
import com.resumeai.auth.dto.PublicKeyResponse;
import com.resumeai.auth.dto.RegisterRequest;
import com.resumeai.auth.model.UserAccount;
import com.resumeai.auth.security.JwtTokenService;
import com.resumeai.auth.security.PasswordCipher;
import com.resumeai.auth.service.UserAccountService;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.security.LoginSession;
import com.resumeai.common.security.LoginSessionProperties;
import com.resumeai.common.security.LoginSessionService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

/**
 * AuthController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String REFRESH_COOKIE = "resumeai_refresh";

    private final UserAccountService userAccountService;
    private final JwtTokenService jwtTokenService;
    private final PasswordCipher passwordCipher;
    private final LoginSessionService loginSessionService;
    private final LoginSessionProperties loginSessionProperties;

    /** 返回登录、注册加密密码用的 RSA 公钥；前端每次提交前取一次。 */
    @GetMapping("/public-key")
    public ApiResponse<PublicKeyResponse> publicKey() {
        return ApiResponse.ok(new PublicKeyResponse(passwordCipher.publicKey()));
    }

    /** 创建新用户账户并登录。 */
    @PostMapping("/register")
    public ApiResponse<AuthResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletResponse response) {
        UserAccount account = userAccountService.register(request.username(), request.password(), request.email());
        return ApiResponse.ok(startSession(account.username(), response));
    }

    /** 校验用户凭据并登录。 */
    @PostMapping("/login")
    public ApiResponse<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletResponse response) {
        UserAccount account = userAccountService.authenticate(request.username(), request.password());
        return ApiResponse.ok(startSession(account.username(), response));
    }

    /** 用 Cookie 里的刷新令牌换一个新的访问令牌。 */
    @PostMapping("/refresh")
    public ApiResponse<AuthResponse> refresh(@CookieValue(name = REFRESH_COOKIE, defaultValue = "") String refreshToken) {
        LoginSession session = loginSessionService.refresh(refreshToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        return ApiResponse.ok(token(session));
    }

    /** 退出登录：删除登录态并清掉刷新令牌 Cookie。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(Authentication authentication, HttpServletResponse response) {
        loginSessionService.delete((String) authentication.getDetails());
        writeRefreshCookie(response, "", Duration.ZERO);
        return ApiResponse.ok(null);
    }

    /** 创建登录态、下发刷新令牌 Cookie，并签发访问令牌。 */
    private AuthResponse startSession(String username, HttpServletResponse response) {
        LoginSessionService.CreatedSession created = loginSessionService.create(username);
        writeRefreshCookie(response, created.refreshToken(), loginSessionProperties.maxLifetime());
        return token(created.session());
    }

    /** 写刷新令牌 Cookie；maxAge 为 0 表示让浏览器删除。 */
    private void writeRefreshCookie(HttpServletResponse response, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path("/api/auth")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /** 签发访问令牌并包装成响应。 */
    private AuthResponse token(LoginSession session) {
        return new AuthResponse(
                jwtTokenService.createToken(session.username(), session.sid()),
                "Bearer",
                jwtTokenService.getExpirationMillis()
        );
    }
}
