package com.zjl.worklog.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 保持登录凭证表的启动期建表：CREATE TABLE IF NOT EXISTS，幂等、重复执行安全。
 *
 * <p>与 AuditSchemaRunner 同一套思路：失败只告警不阻断启动——表缺失时
 * 登录签发/续期会报错，但口令登录本身不受影响；生产变更单可用 db/user_login_grant.sql。
 */
@Component
@Order(31)
public class LoginGrantSchemaRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LoginGrantSchemaRunner.class);

    private final JdbcTemplate jdbcTemplate;

    public LoginGrantSchemaRunner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS user_login_grant (
                      grant_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '凭证的 SHA-256 摘要（hex），不存明文',
                      user_id BIGINT NOT NULL COMMENT '归属用户ID',
                      expires_at DATETIME NOT NULL COMMENT '过期时间（每次续期滑动延长）',
                      create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '首次签发时间',
                      PRIMARY KEY (grant_hash),
                      KEY idx_user (user_id),
                      KEY idx_expiry (expires_at)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='保持登录长效凭证表（只存摘要）'
                    """);
            log.info("保持登录凭证表就绪（user_login_grant）");
        } catch (Exception e) {
            log.warn("保持登录凭证表创建失败，保持登录暂不可用，请手工执行 db/user_login_grant.sql：{}", e.getMessage());
        }
    }
}