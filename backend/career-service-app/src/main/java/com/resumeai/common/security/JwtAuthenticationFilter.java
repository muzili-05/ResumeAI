package com.resumeai.common.security;

import com.resumeai.common.exception.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.List;

/**
 * 校验请求带来的访问令牌和 Redis 登录态，通过后写入当前用户。
 */
@RequiredArgsConstructor
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenVerifier jwtTokenVerifier;
    private final LoginSessionService loginSessionService;

    /** 过滤器里的异常到不了全局异常处理，要用它转交；字段名必须和 Bean 名一致，容器里有两个同类型 Bean。 */
    private final HandlerExceptionResolver handlerExceptionResolver;

    /** 认证通过就记录当前用户，不通过按未登录继续；Redis 不可用时直接返回 503。 */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authorization = request.getHeader(AUTHORIZATION_HEADER);
        if (authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            try {
                jwtTokenVerifier.verify(authorization.substring(BEARER_PREFIX.length()))
                        .filter(session -> loginSessionService.touch(session.sid()))
                        .ifPresent(this::setCurrentUser);
            } catch (BusinessException exception) {
                handlerExceptionResolver.resolveException(request, response, null, exception);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    /** 写入当前用户；登录编号放在 details 里，退出登录时要用。 */
    private void setCurrentUser(LoginSession session) {
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                session.username(),
                null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );
        authentication.setDetails(session.sid());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
