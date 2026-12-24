package com.zjl.worklog.audit;

import com.zjl.worklog.audit.entity.LoginLogEntity;
import com.zjl.worklog.audit.entity.OpLogEntity;
import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.api.PageResponse;
import com.zjl.worklog.security.RequireRole;
import com.zjl.worklog.security.Role;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日志审计查询：仅系统管理员。
 *
 * <p>刻意不挂权限点：审计是「看住所有人」的功能，门槛固定在 ADMIN，
 * 不参与「权限设置」页的下放调整。只提供查询，不提供删改——
 * 过期清理由 AuditCleanupScheduler 按保留期统一做，任何人不能手工抹记录。
 */
@RestController
@RequestMapping("/api/audit")
@RequireRole(value = Role.ADMIN, message = "仅系统管理员可查看审计日志")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping("/op-logs")
    public ApiResponse<PageResponse<OpLogEntity>> opLogs(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) Integer success,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime beginTime,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime) {
        if (page < 1) page = 1;
        if (size < 1) size = 20;
        if (size > 100) size = 100;
        return ApiResponse.ok(auditService.opLogPage(page, size, blankToNull(keyword), blankToNull(module),
                success, beginTime, endTime));
    }

    @GetMapping("/login-logs")
    public ApiResponse<PageResponse<LoginLogEntity>> loginLogs(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer success,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime beginTime,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime) {
        if (page < 1) page = 1;
        if (size < 1) size = 20;
        if (size > 100) size = 100;
        return ApiResponse.ok(auditService.loginLogPage(page, size, blankToNull(keyword), success, beginTime, endTime));
    }

    /** 模块下拉选项：直接来自目录登记，不查库 */
    @GetMapping("/modules")
    public ApiResponse<List<String>> modules() {
        return ApiResponse.ok(OpLogCatalog.modules());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}