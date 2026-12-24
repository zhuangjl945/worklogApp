-- 已有库和新装库均在 service_ticket_module.sql 之后执行。只保存随机浏览器凭证的摘要。
CREATE TABLE IF NOT EXISTS ticket_device_grant (
  device_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '浏览器随机凭证摘要',
  ticket_id BIGINT NOT NULL COMMENT '关联 service_ticket.id',
  expires_at DATETIME NOT NULL COMMENT '本次授权到期时间',
  PRIMARY KEY (device_hash, ticket_id),
  INDEX idx_device_grant_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='报修人浏览器工单授权';
