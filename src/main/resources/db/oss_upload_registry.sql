-- OSS 上传登记表：policy 签发成功后登记上传人，作为「还没保存到业务记录」的新文件的读授权兜底。
-- 与 OssRegistrySchemaRunner 启动建表内容一致，生产变更单可直接执行本脚本。
CREATE TABLE IF NOT EXISTS oss_upload_registry (
  object_key varchar(512) NOT NULL COMMENT 'OSS对象Key',
  user_id bigint DEFAULT NULL COMMENT '上传人用户ID',
  dept_id bigint DEFAULT NULL COMMENT '上传人科室ID',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登记时间',
  PRIMARY KEY (object_key),
  KEY idx_registry_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OSS上传登记（读授权兜底）';
