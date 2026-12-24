-- 安全审计 L-4 配套迁移：付款计划 status 列补 NOT NULL。
-- 先把历史 NULL 回填为默认值 10（待付款），再收紧列定义。
-- 执行：mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/contract_payment_status_fix.sql

UPDATE contract_payment_plan SET status = 10 WHERE status IS NULL;

ALTER TABLE contract_payment_plan
    MODIFY COLUMN status TINYINT NOT NULL DEFAULT 10 COMMENT '状态：10待付款 20已付款 30已逾期';
