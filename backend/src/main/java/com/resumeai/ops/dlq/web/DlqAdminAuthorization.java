package com.resumeai.ops.dlq.web;

import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.ops.dlq.config.DlqAdminProperties;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** DLQ 入口的二次授权，避免普通登录用户获得消息运维权限。 */
@Component
public class DlqAdminAuthorization {
    private final DlqAdminProperties properties;

    public DlqAdminAuthorization(DlqAdminProperties properties) {
        this.properties = properties;
    }

    public void require(Authentication authentication, String providedToken) {
        if (!properties.isEnabled()
                || authentication == null
                || !authentication.isAuthenticated()
                || properties.getAdminToken() == null
                || properties.getAdminToken().isBlank()
                || providedToken == null
                || !MessageDigest.isEqual(
                        properties.getAdminToken().getBytes(StandardCharsets.UTF_8),
                        providedToken.getBytes(StandardCharsets.UTF_8)
                )) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, "DLQ 运维权限未开启或令牌无效");
        }
    }
}
