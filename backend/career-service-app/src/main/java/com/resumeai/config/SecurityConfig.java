package com.resumeai.config;

import com.resumeai.common.security.JsonAccessDeniedHandler;
import com.resumeai.common.security.JsonAuthenticationEntryPoint;
import com.resumeai.common.security.ApiRateLimitFilter;
import com.resumeai.common.security.JwtAuthenticationFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * SecurityConfig 集中声明对应模块需要的 Spring 配置。
 */
@Configuration
public class SecurityConfig {
    /**
     * 创建密码哈希编码器。
     * @return 方法执行结果
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 配置无状态 JWT 安全过滤链。
     *
     * @param http 方法调用所需的 http 参数
     *
     * @param jwtAuthenticationFilter 方法调用所需的 jwtAuthenticationFilter 参数
     *
     * @param authenticationEntryPoint 方法调用所需的 authenticationEntryPoint 参数
     *
     * @param accessDeniedHandler 方法调用所需的 accessDeniedHandler 参数
     * @return 方法执行结果
     * @throws Exception Spring Security 过滤链构建失败时抛出
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ApiRateLimitFilter apiRateLimitFilter,
            JsonAuthenticationEntryPoint authenticationEntryPoint,
            JsonAccessDeniedHandler accessDeniedHandler
    ) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register", "/api/auth/refresh").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/public-key").permitAll()
                        // 健康端点需要同时支持 liveness/readiness 子路径；其他 Actuator 管理端点仍保持 JWT 保护。
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(apiRateLimitFilter, JwtAuthenticationFilter.class)
                .build();
    }
}
