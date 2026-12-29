-- ============================================================
-- 日常巡检模块 inspection_module.sql
-- 范围：机房环境 / 服务器与系统 / 网络设备 / 安全 四个分组（不含业务应用层）
-- 约定：库 work_log_system、utf8mb4、InnoDB、无外键逻辑关联、中文 COMMENT
-- 幂等：可重复执行（IF NOT EXISTS + INSERT IGNORE 固定主键种子）
-- ============================================================
USE work_log_system;

-- 巡检模板分组表
CREATE TABLE IF NOT EXISTS inspection_template_group (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
  group_name VARCHAR(50) NOT NULL COMMENT '分组名称（如：机房环境）',
  sort_order INT NOT NULL DEFAULT 0 COMMENT '排序序号',
  enabled TINYINT NOT NULL DEFAULT 1 COMMENT '启用状态：1-启用，0-停用',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检模板分组表';

-- 巡检模板项表
CREATE TABLE IF NOT EXISTS inspection_template_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
  group_id BIGINT NOT NULL COMMENT '所属分组ID（逻辑关联 → inspection_template_group.id）',
  subgroup_name VARCHAR(50) NOT NULL DEFAULT '其他检查' COMMENT '所属二级检查分组',
  item_name VARCHAR(100) NOT NULL COMMENT '巡检项名称',
  check_points VARCHAR(500) COMMENT '巡检要点说明',
  value_unit VARCHAR(20) COMMENT '数值单位（如 %、℃；为空表示纯三态判断项）',
  sort_order INT NOT NULL DEFAULT 0 COMMENT '组内排序序号',
  enabled TINYINT NOT NULL DEFAULT 1 COMMENT '启用状态：1-启用，0-停用',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  INDEX idx_group_id (group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检模板项表';


-- 巡检单主表（默认每人每日一张，代码层控制）
CREATE TABLE IF NOT EXISTS inspection_record (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
  inspect_date DATE NOT NULL COMMENT '巡检日期',
  user_id BIGINT NOT NULL COMMENT '巡检人ID（逻辑关联 → user.id）',
  user_name VARCHAR(30) NOT NULL COMMENT '巡检人姓名（提交时快照）',
  status TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1-草稿，2-已提交',
  abnormal_count INT NOT NULL DEFAULT 0 COMMENT '异常项数量（提交时统计）',
  remark VARCHAR(500) COMMENT '整单备注',
  reviewer_id BIGINT COMMENT '复核人ID（逻辑关联）',
  reviewer_name VARCHAR(30) COMMENT '复核人姓名（复核时快照）',
  review_time DATETIME COMMENT '复核时间',
  deleted TINYINT NOT NULL DEFAULT 0 COMMENT '软删：1-删除，0-正常',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  INDEX idx_inspect_date (inspect_date),
  INDEX idx_user_id (user_id),
  INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日常巡检单主表（无外键）';

-- 巡检单明细表（提交时快照模板项名称/要点，模板后续修改不影响历史单据）
CREATE TABLE IF NOT EXISTS inspection_record_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
  record_id BIGINT NOT NULL COMMENT '巡检单ID（逻辑关联 → inspection_record.id）',
  template_item_id BIGINT NOT NULL COMMENT '模板项ID（逻辑关联，追溯用）',
  group_name VARCHAR(50) NOT NULL COMMENT '分组名称快照',
  subgroup_name VARCHAR(50) NOT NULL DEFAULT '其他检查' COMMENT '二级检查分组名称快照',
  group_sort INT NOT NULL DEFAULT 0 COMMENT '分组排序快照',
  item_name VARCHAR(100) NOT NULL COMMENT '巡检项名称快照',
  check_points VARCHAR(500) COMMENT '巡检要点快照',
  value_unit VARCHAR(20) COMMENT '数值单位快照',
  item_sort INT NOT NULL DEFAULT 0 COMMENT '组内排序快照',
  result TINYINT NOT NULL DEFAULT 0 COMMENT '结果：0-未填，1-正常，2-异常，3-不适用',
  value_text VARCHAR(100) COMMENT '实测数值（选填，如 24.5、78）',
  abnormal_desc VARCHAR(500) COMMENT '异常说明（result=2 时必填）',
  image_urls VARCHAR(2000) COMMENT '附件图片 objectKey 的 JSON 数组字符串（≤5 张，巡检目录）',
  ticket_id BIGINT COMMENT '关联问题受理工单ID（异常转工单闭环）',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  INDEX idx_record_id (record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日常巡检单明细表（快照模板项）';

-- ============================================================
-- 种子模板（固定主键 + INSERT IGNORE，重复执行不产生重复数据）
-- ============================================================
INSERT IGNORE INTO inspection_template_group (id, group_name, sort_order) VALUES
  (1, '机房环境', 1),
  (2, '服务器与系统', 2),
  (3, '网络设备', 3),
  (4, '安全', 4);

INSERT IGNORE INTO inspection_template_item (id, group_id, subgroup_name, item_name, check_points, value_unit, sort_order) VALUES
  -- 机房环境 / 环境状态
  (1,  1, '环境状态', '温湿度', '温度 18~27℃、湿度 40%~60%，记录实测值', '℃/%', 1),
  (4,  1, '环境状态', '空调', '运行状态与告警面板正常、设定温度正确、无冷凝水/漏水', NULL, 2),
  (6,  1, '环境状态', '漏水检测', '漏水绳/检测点位无报警', NULL, 3),
  -- 机房环境 / 供配电设备
  (2,  1, '供配电设备', 'UPS 运行与负载', '运行正常无告警、非旁路供电，记录负载率；输入输出电压正常', '%', 4),
  (3,  1, '供配电设备', 'UPS 电池组', '电池健康、后备时间满足要求，无鼓包漏液', NULL, 5),
  (5,  1, '供配电设备', '市电/配电柜', '双路供电正常、开关状态正确、无异味异响', NULL, 6),
  -- 机房环境 / 消防与门禁
  (7,  1, '消防与门禁', '消防系统', '气体灭火控制盘状态正常、无故障告警', NULL, 7),
  (8,  1, '消防与门禁', '门禁与监控', '门禁记录正常、摄像头画面可用、机房门关闭', NULL, 8),
  -- 服务器与系统 / 硬件状态
  (10, 2, '硬件状态', '服务器硬件指示灯', '机箱/主板指示灯无告警（ amber/red ）', NULL, 1),
  (11, 2, '硬件状态', '电源与风扇', '冗余电源模块全部在位正常、风扇转速无告警', NULL, 2),
  (12, 2, '硬件状态', '硬盘与 RAID', '硬盘无故障灯、阵列无降级/重建告警', NULL, 3),
  -- 服务器与系统 / 资源使用
  (13, 2, '资源使用', 'CPU 使用率', '核心服务器 CPU 使用率低于 80%，记录峰值', '%', 4),
  (14, 2, '资源使用', '内存使用率', '核心服务器内存使用率低于 85%，记录实测值', '%', 5),
  (15, 2, '资源使用', '磁盘使用率', '各分区使用率低于 85%，记录最高分区值', '%', 6),
  -- 服务器与系统 / 备份与存储
  (16, 2, '备份与存储', '备份存储剩余容量', '剩余容量满足未来 7 天备份增量', 'GB', 7),
  (17, 2, '备份与存储', '备份作业结果', '昨夜备份作业全部成功；失败须记录原因并跟进', NULL, 8),
  -- 服务器与系统 / 系统与服务
  (18, 2, '系统与服务', '虚拟化/超融合平台', '宿主机状态正常、HA 正常、数据存储容量充足、无遗留快照', NULL, 9),
  (19, 2, '系统与服务', '数据库运行状态', '表空间/归档空间充足、无长时间锁阻塞、主备同步正常', NULL, 10),
  -- 网络设备 / 交换与链路
  (22, 3, '交换与链路', '核心交换机状态', 'CPU/内存正常、堆叠/双活状态正常、电源风扇无告警', NULL, 1),
  (23, 3, '交换与链路', '汇聚/接入交换机状态', '运行正常、指示灯无告警', NULL, 2),
  -- 网络设备 / 出口与安全
  (25, 3, '出口与安全', '专线链路连通性', '医保专线、卫健专网、互联网出口连通且质量正常', NULL, 4),
  (26, 3, '出口与安全', '防火墙会话数', '会话数在正常区间，记录当前值', '个', 5),
  (27, 3, '出口与安全', '防火墙策略', '策略无异常变更、HA 主备状态正常、CPU/内存正常', NULL, 6),
  -- 网络设备 / 网络运维
  (28, 3, '网络运维', 'NTP 服务', '各设备与时间源偏差在阈值内、同步状态正常', NULL, 7),
  (29, 3, '网络运维', '无线 AC/AP', 'AC 状态正常、AP 在线率达标；无无线环境选不适用', NULL, 8),
  -- 安全 / 终端安全
  (31, 4, '终端安全', '杀毒服务器版本与病毒库', '服务端版本正常、病毒库为最新、终端覆盖率达标', NULL, 1),
  (32, 4, '终端安全', '杀毒告警处理', '当日病毒告警已全部处置', NULL, 2),
  -- 安全 / 安全审计
  (33, 4, '安全审计', '安全设备告警', '态势感知/日志审计/堡垒机无未处理高危告警', NULL, 3),
  (34, 4, '安全审计', '异常登录检查', '核心服务器/设备无异常账号登录记录', NULL, 4);

