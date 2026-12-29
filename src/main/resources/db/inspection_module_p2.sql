-- ============================================================
-- 日常巡检 P2 增量：异常转工单闭环 + 巡检附件
-- 前置：inspection_module.sql、service_ticket_module.sql 已执行
-- 幂等：可重复执行（information_schema 判断后动态 ALTER，写法同 user_role_module.sql）
-- ============================================================
USE work_log_system;

-- 1) 巡检明细增加附件列：objectKey 的 JSON 数组字符串，每项最多 5 张图片
SET @ddl := (
  SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_record_item' AND COLUMN_NAME = 'image_urls'),
    'SELECT ''image_urls 列已存在，跳过'' AS msg',
    'ALTER TABLE `inspection_record_item` ADD COLUMN `image_urls` VARCHAR(2000) NULL COMMENT ''附件图片 objectKey 的 JSON 数组字符串（≤5 张，巡检目录）'' AFTER `abnormal_desc`'
  )
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 工单渠道列放开可空：内部转单（巡检异常）没有登记渠道，channel_id 为 NULL
--    公开查询链路对内部单天然不可用（access_token_hash 为 NULL，密码比对恒不通过）
SET @ddl := (
  SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'service_ticket' AND COLUMN_NAME = 'channel_id' AND IS_NULLABLE = 'YES'),
    'SELECT ''channel_id 已可空，跳过'' AS msg',
    'ALTER TABLE `service_ticket` MODIFY COLUMN `channel_id` BIGINT NULL COMMENT ''来源渠道（逻辑关联 ticket_channel.id）；内部转单（如巡检异常）无渠道，为 NULL'''
  )
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
