package com.resumeai.auth.controller;

import com.resumeai.auth.dto.UpdateNicknameRequest;
import com.resumeai.auth.dto.UserProfileResponse;
import com.resumeai.auth.model.UserAccount;
import com.resumeai.auth.service.UserAccountService;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;


/**
 * 获取和修改用户信息
 */
@RestController
@RequestMapping("/api/users/me")
@RequiredArgsConstructor
public class UserController {

    private final UserAccountService userAccountService;

    /**
     * 修改用户显示名称
     * @param request
     * @param authentication
     * @return
     */
    @PutMapping("/nickname")
    public ApiResponse<UserProfileResponse> updateNickname(@Valid @RequestBody UpdateNicknameRequest request, Authentication authentication) {
        String username = authentication.getName();
        UserAccount account = userAccountService.updateNickname(username, request.nickname());
        return ApiResponse.ok(toUserProfileResponse(account));
    }

    @GetMapping
   public ApiResponse<UserProfileResponse> getUserInfo(Authentication authentication) {
        String username = authentication.getName();
        return  ApiResponse.ok(userAccountService.findByUsername(username)
                .map(this::toUserProfileResponse)
                .orElseThrow(()-> new BusinessException(ErrorCode.UNAUTHORIZED))
        );
   }



    /** 只挑页面需要的字段返回，不带 id。 */
    private UserProfileResponse toUserProfileResponse(UserAccount userAccount) {
        return new UserProfileResponse(
                userAccount.username(),
                userAccount.nickname(),
                userAccount.email(),
                userAccount.createTime()
        );
    }

}
