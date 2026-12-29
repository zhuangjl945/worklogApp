package com.zjl.worklog.security;

import com.zjl.worklog.common.api.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    /**
     * 口令编码器：DelegatingPasswordEncoder，默认 bcrypt 并带 {bcrypt} 前缀。
     * 前缀的意义是「以后换算法不用洗数据」——校验时按前缀选实现，升级存量哈希可平滑过渡。
     *
     * <p>注意：历史的 NoOpPasswordEncoder（明文）已废弃，明文兼容逻辑收敛在 PasswordService 里。
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtTokenService tokenService,
                                                   TokenRevocationService revocationService,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                // 真正的规则由 SecurityBeansConfig#corsConfigurationSource 提供；未配置来源时等于不放开跨域
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/",
                                "/index.html",
                                "/login",
                                "/assets/**",
                                "/vite.svg",
                                "/favicon.ico",
                                "/api/auth/login",
                                "/api/auth/captcha",
                                // 保持登录续期：短效 token 已过期才来调它，不能要求登录态；凭证校验在服务内
                                "/api/auth/refresh",
                                // 登出必须幂等：token 过期也要能清掉长效 Cookie，否则退出后刷新又自动登回来
                                "/api/auth/logout"
                        ).permitAll()
                        // 登录接口本身不靠登录态。暴力破解由验证码、IP 限速和失败锁定挡住，见 LoginGuard。
                        // 手机端问题登记：静态页面入口 + 免登录接口
                                // 免登录接口靠「服务端签发的一次性 form token + 三级限流 + 蜜罐」保护，不靠登录态；
                                // 二维码里不含任何凭据（原方案的 HMAC 签名已作废，见实施方案附录 B.1）
                        .requestMatchers(
                                "/m",
                                "/m/**",
                                "/api/public/**"
                        ).permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // SPA 前端路由（history 模式深链）：显式枚举放行，交给 SpaFallbackController 转发 index.html。
                        // 新增一级前端路由时必须同步补这里，否则深链会被下面的默认拒绝挡成 403。
                        .requestMatchers(
                                "/home", "/work-records", "/tickets", "/tickets/**", "/board",
                                "/supplier/**", "/db-doc/**", "/sql-snippets",
                                "/contract/**", "/credential",
                                "/depts", "/users", "/user-roles", "/work-categories",
                                "/ticket-channels", "/sys-configs", "/permissions", "/audit-logs",
                                "/reports/**"
                        ).permitAll()
                        // 默认拒绝（安全审计 M-2）：未枚举的路径一律 403，
                        // 不再把 /actuator、/.git 之类的探测请求兜底成 index.html
                        .anyRequest().denyAll()
                )
                .addFilterBefore(new JwtAuthFilter(tokenService, revocationService), UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            try {
                                writeJson(response, objectMapper, ApiResponse.fail(401, "未登录或登录已过期"));
                            } catch (Exception ignored) {
                            }
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            try {
                                writeJson(response, objectMapper, ApiResponse.fail(403, "无权限"));
                            } catch (Exception ignored) {
                            }
                        })
                );

        return http.build();
    }

    private void writeJson(HttpServletResponse response, ObjectMapper objectMapper, Object body) throws Exception {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
