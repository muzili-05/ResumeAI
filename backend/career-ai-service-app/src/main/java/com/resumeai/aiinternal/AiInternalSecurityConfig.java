package com.resumeai.aiinternal;

import com.resumeai.aicontract.AiContract;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aiclient.AiRuntimeProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
public class AiInternalSecurityConfig {
    @Bean
    InternalRequestFilter internalRequestFilter(AiRuntimeProperties properties, ObjectMapper objectMapper) {
        return new InternalRequestFilter(properties, objectMapper);
    }

    @Bean
    SecurityFilterChain aiSecurityFilterChain(
            HttpSecurity http,
            InternalRequestFilter internalRequestFilter
    ) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                        .requestMatchers(AiContract.INTERNAL_PATH_PREFIX + "**").permitAll()
                        .anyRequest().denyAll())
                .addFilterBefore(internalRequestFilter, AnonymousAuthenticationFilter.class)
                .build();
    }
}
