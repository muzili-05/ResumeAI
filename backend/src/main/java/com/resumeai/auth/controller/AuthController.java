package com.resumeai.auth.controller;

import com.resumeai.auth.dto.AuthResponse;
import com.resumeai.auth.dto.LoginRequest;
import com.resumeai.auth.dto.RegisterRequest;
import com.resumeai.auth.model.UserAccount;
import com.resumeai.auth.security.JwtTokenService;
import com.resumeai.auth.service.UserAccountService;
import com.resumeai.common.api.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AuthController 提供对应业务的 HTTP 接口并封装统一响应。
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserAccountService userAccountService;
    private final JwtTokenService jwtTokenService;

    /**
     * 创建新用户账户并签发访问令牌。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    @PostMapping("/register")
    public ApiResponse<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        UserAccount account = userAccountService.register(request.username(), request.password(), request.email());
        return ApiResponse.ok(token(account.username()));
    }

    /**
     * 校验用户凭据并签发访问令牌。
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    @PostMapping("/login")
    public ApiResponse<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        UserAccount account = userAccountService.authenticate(request.username(), request.password());
        return ApiResponse.ok(token(account.username()));
    }

    private AuthResponse token(String username) {
        return new AuthResponse(jwtTokenService.createToken(username), "Bearer", jwtTokenService.getExpirationMillis());
    }
}
