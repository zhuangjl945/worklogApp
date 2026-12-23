package com.zjl.worklog.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * 注册操作日志过滤器。
 *
 * <p>order 取 LOWEST_PRECEDENCE - 10：在 Spring Security（order = -100）之后、
 * DispatcherServlet 之前。这样 401 的未登录请求不会进日志（安全链已挡回），
 * 而进了 MVC 的请求——包括被角色拦截器 403 的——都能记下来。
 */
@Configuration
public class AuditWebConfig {

    @Bean
    public FilterRegistrationBean<OpLogFilter> opLogFilterRegistration(AuditService auditService,
                                                                       ObjectMapper objectMapper) {
        FilterRegistrationBean<OpLogFilter> reg = new FilterRegistrationBean<>(new OpLogFilter(auditService, objectMapper));
        reg.addUrlPatterns("/api/*");
        reg.setName("opLogFilter");
        reg.setOrder(Ordered.LOWEST_PRECEDENCE - 10);
        return reg;
    }
}