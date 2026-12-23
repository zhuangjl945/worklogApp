-- ============================================================
-- 日志审计模块：操作日志 + 登录日志
--
-- 应用启动时 AuditSchemaRunner 会自动建这两张表（IF NOT EXISTS，幂等），
-- 本文件用于人工审阅与生产变更单，内容与启动建表一致。
--
-- 保留期：默认 180 天，可在 sys_config 里加 system.audit_retain_days 调整
-- （7 ~ 3650），AuditCleanupScheduler 每天 03:40 分批清理。
-- ============================================================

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作日志';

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录日志';

-- 可选：调整审计日志保留天数（默认 180，不插这条也按 180 运行）
-- INSERT INTO sys_config (config_group, config_key, config_value, config_label, config_desc, sort_order)
-- VALUES ('system', 'audit_retain_days', '180', '审计日志保留天数', '操作/登录日志保留天数，范围 7~3650，每天凌晨自动清理', 99);