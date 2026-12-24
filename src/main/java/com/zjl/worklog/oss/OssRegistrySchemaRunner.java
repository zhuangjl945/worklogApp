package com.zjl.worklog.oss;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * OSS 上传登记表的启动期建表：CREATE TABLE IF NOT EXISTS，幂等、多实例重复执行安全。
 *
 * <p>与 AuditSchemaRunner 同一套思路：失败只告警不阻断启动。
 * 生产变更单可用 db/oss_upload_registry.sql，内容与这里一致。
 */
@Component
@Order(31)
public class OssRegistrySchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OssRegistrySchemaRunner.class);

    private final JdbcTemplate jdbcTemplate;

    public OssRegistrySchemaRunner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS oss_upload_registry (
                      object_key varchar(512) NOT NULL COMMENT 'OSS对象Key',
                      user_id bigint DEFAULT NULL COMMENT '上传人用户ID',
                      dept_id bigint DEFAULT NULL COMMENT '上传人科室ID',
                      created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登记时间',
                      PRIMARY KEY (object_key),
                      KEY idx_registry_user (user_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OSS上传登记（读授权兜底）'
                    """);
            log.info("OSS 上传登记表就绪（oss_upload_registry）");
        } catch (Exception e) {
            log.warn("OSS 上传登记表创建失败，新上传文件的读授权将不可用，请手工执行 db/oss_upload_registry.sql：{}", rootCauseMessage(e));
        }
    }

    /**
     * 取最底层异常信息。
     *
     * <p>Spring 会把数据库错误包装成 BadSqlGrammarException，日志里只看到「bad SQL grammar」；
     * 真正原因在 cause 里（例如账号缺少 CREATE 权限 1142、
     * MySQL 版本过低不支持 datetime DEFAULT CURRENT_TIMESTAMP 报 1067 等）。
     */
    private static String rootCauseMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getClass().getSimpleName() + ": " + cur.getMessage();
    }
}
