package com.resumeai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 简历解析 Worker 复用业务制品但不对外提供接口：app.public-api.enabled=false 时，
 * 所有 /api/* 在进入 Spring Security 之前直接返回 404；Actuator 健康检查与指标不受影响。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.public-api.enabled", havingValue = "false")
public class PublicApiSwitchConfig {

    @Bean
    FilterRegistrationBean<PublicApiDisabledFilter> publicApiDisabledFilter(ObjectMapper objectMapper) {
        var registration = new FilterRegistrationBean<>(new PublicApiDisabledFilter(objectMapper));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static final class PublicApiDisabledFilter extends OncePerRequestFilter {
        private final ObjectMapper objectMapper;

        PublicApiDisabledFilter(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getWriter(),
                    ApiResponse.fail(ErrorCode.RESOURCE_NOT_FOUND, "当前实例不提供公共接口"));
        }
    }
}
