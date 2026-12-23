package com.zjl.worklog.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 审计表的启动期建表：CREATE TABLE IF NOT EXISTS，幂等、多实例重复执行安全。
 *
 * <p>与 UserRoleMigrationRunner 同一套思路：失败只告警不阻断启动——
 * 日志表缺失时 AuditService 的写入会逐条告警，业务完全不受影响。
 * 生产变更单可用 db/audit_module.sql，内容与这里一致。
 */
@Component
@Order(30)
public class AuditSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuditSchemaRunner.class);

    private final JdbcTemplate jdbcTemplate;

    public AuditSchemaRunner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS sys_op_log (
                      id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
                      user_id bigint DEFAULT NULL COMMENT '操作人ID',
                      username varchar(64) DEFAULT NULL COMMENT '操作人账号',
                      real_name varchar(64) DEFAULT NULL COMMENT '操作人姓名',
                      module varchar(32) NOT NULL DEFAULT '' COMMENT '业务模块',
                      action varchar(64) NOT NULL DEFAULT '' COMMENT '动作',
                      http_method varchar(8) NOT NULL COMMENT 'HTTP方法',
                      uri varchar(255) NOT NULL COMMENT '请求路径',
                      target_id varchar(64) DEFAULT NULL COMMENT '目标对象ID（路径最后一个数字段）',
                      detail varchar(1000) DEFAULT NULL COMMENT '请求参数摘要（敏感字段已脱敏）',
                      ip varchar(64) DEFAULT NULL COMMENT '来源IP',
                      user_agent varchar(255) DEFAULT NULL COMMENT '浏览器UA',
                      success tinyint NOT NULL DEFAULT 1 COMMENT '1成功 0失败',
                      error_msg varchar(255) DEFAULT NULL COMMENT '失败原因',
                      cost_ms int NOT NULL DEFAULT 0 COMMENT '耗时毫秒',
                      create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
                      PRIMARY KEY (id),
                      KEY idx_op_time (create_time),
                      KEY idx_op_user (username, create_time),
                      KEY idx_op_module (module, create_time)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作日志'
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS sys_login_log (
                      id bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
                      user_id bigint DEFAULT NULL COMMENT '用户ID（账号不存在时为空）',
                      username varchar(64) DEFAULT NULL COMMENT '登录账号',
                      real_name varchar(64) DEFAULT NULL COMMENT '姓名',
                      ip varchar(64) DEFAULT NULL COMMENT '来源IP',
                      user_agent varchar(255) DEFAULT NULL COMMENT '浏览器UA',
                      success tinyint NOT NULL DEFAULT 0 COMMENT '1成功 0失败',
                      fail_reason varchar(255) DEFAULT NULL COMMENT '失败原因',
                      create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
                      PRIMARY KEY (id),
                      KEY idx_login_time (create_time),
                      KEY idx_login_user (username, create_time)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录日志'
                    """);
            log.info("审计日志表就绪（sys_op_log / sys_login_log）");
        } catch (Exception e) {
            log.warn("审计日志表创建失败，操作/登录日志将暂不可用，请手工执行 db/audit_module.sql：{}", rootCauseMessage(e));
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