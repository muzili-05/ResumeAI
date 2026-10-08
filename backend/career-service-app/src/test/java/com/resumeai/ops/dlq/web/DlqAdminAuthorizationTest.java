package com.resumeai.ops.dlq.web;

import com.resumeai.common.exception.BusinessException;
import com.resumeai.ops.dlq.config.DlqAdminProperties;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class DlqAdminAuthorizationTest {
    @Test
    void requiresEnabledFeatureAuthenticatedUserAndExactToken() {
        DlqAdminProperties properties = new DlqAdminProperties();
        properties.setEnabled(true);
        properties.setAdminToken("test-token");
        DlqAdminAuthorization authorization = new DlqAdminAuthorization(properties);
        var authentication = UsernamePasswordAuthenticationToken.authenticated("ops", null, java.util.List.of());

        assertThatCode(() -> authorization.require(authentication, "test-token"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> authorization.require(authentication, "wrong"))
                .isInstanceOf(BusinessException.class);
        properties.setEnabled(false);
        assertThatThrownBy(() -> authorization.require(authentication, "test-token"))
                .isInstanceOf(BusinessException.class);
    }
}
