package com.zjl.worklog.audit;

import com.zjl.worklog.config.SysConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 审计日志的保留期清理：每天凌晨 03:40 删一批过期数据。
 *
 * <p>保留天数从 sys_config（system.audit_retain_days）现读，默认 180 天，
 * 夹在 180 ~ 3650 之间——等保 2.0 要求日志留存不少于 6 个月，
 * 参数页写错也不至于把日志提前清空或无限膨胀。
 * 与 TicketScheduler 一样靠 @EnableScheduling 驱动，异常吞掉等下一轮。
 */
@Component
public class AuditCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(AuditCleanupScheduler.class);

    private final AuditService auditService;
    private final SysConfigService sysConfig;

    public AuditCleanupScheduler(AuditService auditService, SysConfigService sysConfig) {
        this.auditService = auditService;
        this.sysConfig = sysConfig;
    }

    @Scheduled(cron = "0 40 3 * * ?")
    public void purgeExpired() {
        try {
            int days = sysConfig.getInt(SysConfigService.GROUP_SYSTEM,
                    SysConfigService.KEY_AUDIT_RETAIN_DAYS, 180);
            // 下限 180 天：审计 L-3，日志留存不得少于 6 个月（等保 2.0）
            days = Math.max(180, Math.min(days, 3650));
            int deleted = auditService.purgeBefore(LocalDateTime.now().minusDays(days));
            if (deleted > 0) {
                log.info("审计日志清理完成：保留 {} 天，删除 {} 条", days, deleted);
            }
        } catch (Exception ex) {
            log.error("审计日志清理失败，等待下一轮重试", ex);
        }
    }
}