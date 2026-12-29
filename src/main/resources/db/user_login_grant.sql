-- 保持登录（Remember-Me）长效凭证表
-- 登录成功后向浏览器下发 HttpOnly Cookie，凭证本体只存在于 Cookie 中，
-- 库里仅存 SHA-256 摘要（与 ticket_device_grant 同一套做法），拖库也拿不到可用凭证。
-- 每次续期滑动延长有效期；退出登录 / 改密 / 管理员强制下线时按用户整批删除。
USE work_log_system;

CREATE TABLE IF NOT EXISTS user_login_grant (
  grant_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '凭证的 SHA-256 摘要（hex），不存明文',
  user_id BIGINT NOT NULL COMMENT '归属用户ID',
  expires_at DATETIME NOT NULL COMMENT '过期时间（每次续期滑动延长）',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '首次签发时间',

  PRIMARY KEY (grant_hash),
  INDEX idx_user (user_id),
  INDEX idx_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='保持登录长效凭证表（只存摘要）';