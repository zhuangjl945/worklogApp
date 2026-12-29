package com.zjl.worklog.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;

public class JwtAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);

    private final JwtTokenService tokenService;
    private final TokenRevocationService revocationService;

    public JwtAuthFilter(JwtTokenService tokenService, TokenRevocationService revocationService) {
        this.tokenService = tokenService;
        this.revocationService = revocationService;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String uri = request.getRequestURI();
        // 免登录路径直接跳过本过滤器，省掉一次无意义的签名校验：
        // 1) 登录接口本身还没有 token；2) /api/public/** 是手机端访客接口，靠渠道签名 + 限流保护；
        // 3) 静态资源与 SPA 页面壳（.html）不需要身份。
        // 注意：跳过过滤器意味着 UserContext 为空，这些接口内部绝不可依赖登录态。
        return "/api/auth/login".equals(uri)
                || "/api/auth/captcha".equals(uri)
                // 续期本来就是「token 已过期」时才调的，校验过期 token 只会白刷一条 warn
                || "/api/auth/refresh".equals(uri)
                || uri.startsWith("/api/public/")
                || uri.startsWith("/assets/")
                || uri.endsWith(".html");
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        try {
            String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (auth != null && auth.startsWith("Bearer ")) {
                try {
                    String token = auth.substring(7).trim();
                    if (!token.isEmpty()) {
                        Claims claims = tokenService.parseClaims(token);

                        // 吊销检查（审计 M-1）：登出/被管理员强制下线的 token 按未登录处理
                        if (revocationService.isRevoked(token, claims)) {
                            log.debug("JWT 已吊销，按未登录处理");
                            filterChain.doFilter(request, response);
                            return;
                        }

                        Long userId = Long.valueOf(claims.getSubject());
                        String username = claims.get("username", String.class);
                        Long deptId = claims.get("deptId", Long.class);
                        String realName = claims.get("realName", String.class);
                        // 签发于角色体系之前的旧 token 没有 role claim，Role.of(null) 兜底成 USER：
                        // 宁可让老 token 权限变小，也不能让它绕过收口
                        Role role = Role.of(claims.get("role", String.class));

                        UserContext.set(new CurrentUser(userId, username, deptId, realName, role));

                        User principal = new User(username, "N/A", Collections.emptyList());
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                } catch (Exception e) {
                    log.warn("JWT failed: {}", e.getMessage());
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            UserContext.clear();
        }
    }
}
