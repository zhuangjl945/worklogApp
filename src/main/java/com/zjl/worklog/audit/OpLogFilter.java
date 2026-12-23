package com.zjl.worklog.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.audit.entity.OpLogEntity;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;

/**
 * 操作日志采集：管理端 /api/** 的写操作（POST/PUT/PATCH/DELETE）逐条留痕。
 *
 * <p>为什么用过滤器而不是拦截器：失败也要记。业务异常被 GlobalExceptionHandler
 * 接住后拦截器拿不到响应体，而这里缓存响应原文，code/msg 都能取到；
 * 角色拦截器直接写出的 403 也一并覆盖。
 *
 * <p>注册在安全链之后（见 AuditWebConfig）：走到这里的请求必然已过认证，
 * 且 JwtAuthFilter 尚未清理 UserContext，操作人信息在本线程还取得到。
 *
 * <p>不记的：普通查询（GET 等）、手机端访客接口 /api/public/**（有自己的工单日志）、
 * 登录与验证码（登录日志单独记，验证码是高频噪音）。
 *
 * <p>例外（审计 M-3）：敏感读取也必须留痕——凭据明文查看（/api/credential/{id}/reveal）
 * 与附件代理下载（/api/oss/file）。下载路径不缓存响应体，避免大文件整份进堆。
 */
public class OpLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(OpLogFilter.class);

    /** 请求体最多缓存 8KB：摘要用途足够，也防止大报文把内存吃掉 */
    private static final int BODY_CACHE_LIMIT = 8192;

    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public OpLogFilter(AuditService auditService, ObjectMapper objectMapper) {
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                || "OPTIONS".equalsIgnoreCase(method) || "TRACE".equalsIgnoreCase(method)) {
            // 敏感读取例外（审计 M-3）：明文查看与附件下载属于高风险操作，必须留痕
            return !isSensitiveRead(uri);
        }
        return !uri.startsWith("/api/")
                || uri.startsWith("/api/public/")
                || "/api/auth/login".equals(uri)
                || "/api/auth/captcha".equals(uri);
    }

    /** 敏感 GET 清单：凭据明文查看、OSS 附件代理下载 */
    private static boolean isSensitiveRead(String uri) {
        return (uri.startsWith("/api/credential/") && uri.endsWith("/reveal"))
                || "/api/oss/file".equals(uri);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        // 附件下载走原始响应：不缓存响应体（最大 100MB 的文件不能整份复制进堆），
        // 结果只按 HTTP 状态判定，其余字段照常留痕
        if ("/api/oss/file".equals(request.getRequestURI())) {
            long start = System.nanoTime();
            try {
                filterChain.doFilter(request, response);
            } finally {
                try {
                    capture(request, new byte[0], response, null, start);
                } catch (Exception e) {
                    log.warn("操作日志采集失败：{}", e.getMessage());
                }
            }
            return;
        }
        ContentCachingRequestWrapper req = new ContentCachingRequestWrapper(request, BODY_CACHE_LIMIT);
        ContentCachingResponseWrapper res = new ContentCachingResponseWrapper(response);
        long start = System.nanoTime();
        try {
            filterChain.doFilter(req, res);
        } finally {
            try {
                capture(req, req.getContentAsByteArray(), res, res.getContentAsByteArray(), start);
            } catch (Exception e) {
                // 采集自身出错绝不能影响业务响应
                log.warn("操作日志采集失败：{}", e.getMessage());
            }
            res.copyBodyToResponse();
        }
    }

    private void capture(HttpServletRequest req, byte[] requestBody,
                         HttpServletResponse res, byte[] responseBody, long start) {
        OpLogEntity entity = new OpLogEntity();
        CurrentUser cu = UserContext.get();
        if (cu != null) {
            entity.setUserId(cu.getId());
            entity.setUsername(cu.getUsername());
            entity.setRealName(cu.getRealName());
        }

        String uri = req.getRequestURI();
        OpLogCatalog.Named named = OpLogCatalog.resolve(req.getMethod(), uri);
        entity.setModule(named.module());
        entity.setAction(named.action());
        entity.setHttpMethod(req.getMethod());
        entity.setUri(truncate(uri, 255));
        entity.setTargetId(targetIdOf(uri));
        entity.setIp(truncate(req.getRemoteAddr(), 64));
        entity.setUserAgent(truncate(req.getHeader("User-Agent"), 255));
        entity.setCostMs((int) Math.min((System.nanoTime() - start) / 1_000_000L, Integer.MAX_VALUE));
        entity.setDetail(OpLogDetailSanitizer.build(
                req.getQueryString(), requestBody, req.getContentType(), objectMapper));

        // 结果按响应体 code 判定：HTTP 恒为 200 是本站约定，业务失败也体现在 code 上
        int success = 1;
        String errorMsg = null;
        byte[] body = responseBody == null ? new byte[0] : responseBody;
        boolean judged = false;
        try {
            JsonNode node = body.length == 0 ? null : objectMapper.readTree(body);
            if (node != null && node.has("code")) {
                judged = true;
                int code = node.path("code").asInt(-1);
                if (code != 0) {
                    success = 0;
                    errorMsg = node.path("msg").asText("");
                }
            }
        } catch (Exception e) {
            // 响应不是 JSON：走下面的 HTTP 状态兜底
        }
        // 空响应或非 JSON（文件下载、异常直写等）：按 HTTP 状态兜底
        if (!judged && res.getStatus() >= 400) {
            success = 0;
            errorMsg = "HTTP " + res.getStatus();
        }
        entity.setSuccess(success);
        entity.setErrorMsg(truncate(errorMsg, 255));

        auditService.recordOp(entity);
    }

    /** 路径里最后一个纯数字段视作目标对象 ID（如 /api/work/records/12/logs/34 → 34） */
    private static String targetIdOf(String uri) {
        String[] parts = uri.split("/");
        for (int i = parts.length - 1; i >= 0; i--) {
            String p = parts[i];
            if (!p.isEmpty() && p.length() <= 19 && p.chars().allMatch(Character::isDigit)) {
                return p;
            }
        }
        return null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}