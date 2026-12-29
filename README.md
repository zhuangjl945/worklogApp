# 医信运维系统

Spring Boot 3 + Vue 3 的医院信息运维管理平台：日常工作记录与任务看板、手机扫码报修（服务工单）与满意度评价、供应商与合同、数据库表结构文档、凭据保管库与个人常用 SQL。

[![Java](https://img.shields.io/badge/Java-17-orange)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.10-brightgreen)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.5.24-4FC08D)](https://vuejs.org/)

## 项目简介

系统按「员工产出」和「外部请求」拆开：工作记录是员工自己的任务与工作量；服务工单是报修人扫码提交的问题，受理后可转成工作记录，再进入看板与统计。工单完成后报修人可在手机端做满意度评价，管理端有对应报表。

数据库运维是另一条主线：厂商建表脚本 / Excel 数据字典解析归档成三级表结构目录（业务系统 → 数据库用户 → 表），配凭据保管库（AES-256-GCM 加密）与个人常用 SQL 收藏。

身份是三级内置角色（`user.role`：USER / DEPT_ADMIN / ADMIN），不另建 RBAC 表。权限点可在管理端「只收紧、不放宽」。生产形态是 Nginx 直发前端 `dist` 并反代后端；手机端 H5 走公开路径 `/m/**`，免登录。

### 主要能力

- **工作记录**：创建 / 编辑 / 查询 / 删除，处理日志、费用、任务转移与审批；分类可带新建填写模板
- **日常巡检**：按一级分类和二级检查分组录入巡检项，支持正常 / 异常 / 不适用、实测值、异常说明、现场照片、草稿保存、提交锁定、打印与 Excel 导出；巡检模板支持维护一级分类、二级分组、检查项、检查要点、数值单位、排序和启停状态
- **任务看板**：按本人 / 本科室 / 全部科室查看任务（后两档受权限点控制）
- **服务工单**：扫码免登录登记、受理台流转、转工作记录；报修人凭单号 + 查询密码看进度，也可用浏览器设备授权免密码查「我的工单」；完成后可评 1~5 星满意度；新工单可推送钉钉群提醒（默认关闭）
- **供应商 / 合同**：供应商与联系人、合同生命周期（含长期合同）、付款计划与到期提醒
- **报表**：工作量分类统计、工单满意度统计（ECharts），跨科室筛选受权限控制
- **数据库文档**：SQL DDL 解析（MySQL / Oracle / PostgreSQL / SQL Server / 达梦）与 Excel 数据字典导入，三级目录归档、增量合并、版本留痕、人工修订、整库对账
- **凭据保管库**：AES-256-GCM 加密存储密码 / 密钥，分类、标签、过期提醒（30 天内到期标注）。仅系统管理员可访问
- **常用 SQL**：个人私有的 SQL 收藏，自填分类与数据库类型（mysql / oracle / postgresql / sqlserver / dm / kingbase），一键复制，不执行
- **系统管理**：科室树、员工、人员角色、参数配置、权限设置、登记渠道（二维码）
- **审计日志**：所有写操作自动留痕（谁、何时、哪个模块、成败、IP、参数摘要），敏感参数（密码 / token 等）脱敏，登录成功与失败都记录；仅系统管理员可查，默认保留 180 天（下限 180，等保 2.0 留存不少于 6 个月），每天 03:40 自动清理，保留天数可在参数配置 `audit_retain_days` 调整（180~3650）
- **文件**：阿里云 OSS 直传（私有读 bucket + 签名 URL），手机拍照走访客 policy；上传登记兜底读授权，未挂业务记录的新文件仅上传者本人可读，删除限本人或 ADMIN
- **认证**：JWT；图形验证码 + IP 限速 + 账号 / IP 失败锁定防爆破；口令 BCrypt（存量明文启动时迁移）；保持登录（Remember-Me）：登录默认下发长效 HttpOnly Cookie（默认 30 天，参数 `system|remember_me_days` 可调 1~90），短效 token 过期后静默续期，钉钉推送链接隔天点开也不用重新登录；退出登录 / 改密 / 禁用 / 调角色即作废

## 项目截图

登录页

![登录页](docs/screenshots/login.jpg)

首页

![首页](docs/screenshots/home.jpg)

工作记录

![工作记录](docs/screenshots/work-records.jpg)

问题受理台

![问题受理台](docs/screenshots/tickets.jpg)

手机端进度查询（免登录）

![手机端进度查询](docs/screenshots/mobile-query.jpg)

## 技术栈

### 后端

| 技术 | 版本 | 说明 |
|------|------|------|
| JDK | 17+ | 运行与编译 |
| Spring Boot | 3.5.10 | Web / Validation / Security |
| Tomcat（内嵌） | 10.1.62 | 覆盖 Boot 自带版本（安全修复）；已移除内嵌 WebSocket 模块 |
| MyBatis | 3.0.3 | ORM |
| MySQL | 8.0+ | 数据存储 |
| JWT (jjwt) | 0.11.5 | 无状态登录 |
| JSqlParser | 4.9 | DDL / SQL 解析（数据库文档） |
| 阿里云 OSS SDK | 3.17.4 | 附件直传与签名 |
| Maven | 3.6+ | 构建 |

### 前端

| 技术 | 版本 | 说明 |
|------|------|------|
| Vue | 3.5.24 | 管理端 + 手机 H5 |
| Vite | 7.2.4 | 开发与打包 |
| Element Plus | 2.13.2 | 管理端 UI |
| Vue Router | 4.6.4 | History 模式 |
| Axios | 1.13.4 | 请求；开发态经 Vite 代理 `/api` |
| ECharts | 6.0.0 | 首页、报表与 ER 图 |
| XLSX (SheetJS) | 0.20.3 | Excel 导出与数据字典本地解析 |
| lodash-es | 4.17.23 | 工具函数 |

## 环境要求

- JDK 17+
- Node.js 20+（Vite 7）
- Maven 3.6+
- MySQL 8.0+
- 使用附件时：阿里云 OSS Bucket 与 AccessKey

## 快速开始

### 1. 克隆

```bash
git clone https://github.com/zhuangjl945/worklogApp.git
cd worklogApp
```

### 2. 建库并执行脚本

```sql
CREATE DATABASE IF NOT EXISTS work_log_system
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

`work_record_module.sql` 里也会 `CREATE DATABASE IF NOT EXISTS`。其余脚本假定库已存在，按顺序执行：

```bash
# 用户、科室、工作记录 / 分类（含模板列）/ 状态 / 日志 / 费用 / 转移
mysql -u root -p work_log_system < src/main/resources/db/work_record_module.sql

# 供应商、合同（含长期合同）、付款计划
mysql -u root -p work_log_system < src/main/resources/db/contract_module.sql

# 系统参数（含工单表单规则、限流、流转、钉钉通知等预置项）
mysql -u root -p work_log_system < src/main/resources/db/sys_config_module.sql

# user.role 列；启动时 UserRoleMigrationRunner 也会补列并把 username=admin 升为 ADMIN
mysql -u root -p work_log_system < src/main/resources/db/user_role_module.sql

# 权限点种子（可选；未执行则按代码内置下限运行）
mysql -u root -p work_log_system < src/main/resources/db/permission_module.sql

# 登记渠道、服务工单（含满意度评价列）、工单流转日志
mysql -u root -p work_log_system < src/main/resources/db/service_ticket_module.sql

# 报修人浏览器设备授权（「我的工单」免查询密码）
mysql -u root -p work_log_system < src/main/resources/db/ticket_device_grant.sql

# 数据库文档分析（批次记录）
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/db_doc_module.sql
# 表结构目录 v2（业务系统 / 数据库用户 / 表 / 历史版本；可重复执行）
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/db_doc_module_v2.sql

# 凭据保管库
mysql -u root -p work_log_system < src/main/resources/db/credential_module.sql

# 个人常用 SQL（新库已含分类与数据库类型列）
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/sql_snippet.sql

# 日常巡检模板、巡检单、巡检明细（正式初始化必须执行）
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/inspection_module.sql
```

以下表由应用启动时自动创建（幂等），无需手工执行；对应脚本保留在 `db/` 下供人工审阅与生产变更单使用：

- `sys_op_log` / `sys_login_log`（审计日志，`AuditSchemaRunner`；脚本 `audit_module.sql`）
- `oss_upload_registry`（OSS 上传登记，`OssRegistrySchemaRunner`；脚本 `oss_upload_registry.sql`）
- `user_login_grant`（保持登录长效凭证，`LoginGrantSchemaRunner`；脚本 `user_login_grant.sql`）

**已有库升级**时按需补执行（新库均已包含，跳过即可）：

```bash
mysql -u root -p work_log_system < src/main/resources/db/work_category_template.sql      # 工作分类模板列
mysql -u root -p work_log_system < src/main/resources/db/contract_long_term.sql          # 合同长期有效
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/contract_payment_status_fix.sql  # 付款状态回填并收紧 NOT NULL
mysql --default-character-set=utf8mb4 -u root -p work_log_system < src/main/resources/db/sql_snippet_catalog.sql          # 常用 SQL 分类 / 数据库类型列（幂等）
```

`inspection_module_p2.sql` 是旧版本的巡检附件与异常转工单增量脚本。正式新库直接执行 `inspection_module.sql`，不需要执行 P2 脚本。只有已运行旧版巡检脚本、且缺少 `image_urls` 或工单 `channel_id` 可空定义的历史数据库，才需要单独评估是否补执行。

脚本均无外键，表之间是逻辑关联。

含中文注释的脚本必须带 `--default-character-set=utf8mb4` 执行：Windows 上 mysql 客户端默认按 gbk 连库，不带这个参数会把列注释写成乱码，事后只能再跑 ALTER 返工。

### 3. 后端配置

仓库里的 `application.yml` 被 `.gitignore` 忽略。复制模板：

```bash
cp src/main/resources/application.yml.example src/main/resources/application.yml
```

至少配置：

| 项 | 说明 |
|----|------|
| `spring.datasource.*` | 本机开发建议 `127.0.0.1`。不要用本机公网 IP 回连 MySQL（云安全组常丢这种流量） |
| `MYSQL_PROD_USER` / `MYSQL_PROD_PASS` | 数据库账号 |
| `JWT_SECRET` | **必填**，≥32 字节随机串；不合格会直接拒绝启动（`JwtProps`） |
| `CREDENTIAL_AES_KEY` | **必填**，Base64 编码的 32 字节随机密钥（凭据保管库）。未配置或沿用已泄露的历史默认值会直接拒绝启动（`CredentialCryptoProps`） |
| `ALIYUN_OSS_ACCESS_KEY_ID` / `SECRET` | 上传附件时必填 |
| `SERVER_ADDRESS` | 可选，默认 `127.0.0.1`（由 Nginx 对外）。本机直连开发时设 `0.0.0.0` |
| `TICKET_LAN_ORIGINS` | 可选，逗号分隔的完整 origin 白名单（如 `http://192.168.1.10:8080`），手机端登记页展示的局域网备选地址。不配置则只返回请求自身 origin，不枚举网卡 |
| `TICKET_DINGTALK_WEBHOOK` / `SECRET` / `AT_MOBILES` | 可选，钉钉推送兜底配置；也可在「参数配置 → 工单通知」维护（参数页值优先），见下文 |
| `cors.allowed-origins` | 留空 = 只允许同源（当前推荐）。H5 与 API 不同域时再配 |

生成 JWT 密钥：

```powershell
# PowerShell
-join ((48..57)+(97..122) | Get-Random -Count 48 | ForEach-Object {[char]$_})
```

```bash
# Linux / macOS
openssl rand -base64 48
```

生成凭据保管库密钥（`CREDENTIAL_AES_KEY`）：

```powershell
# PowerShell：32 字节随机数转 Base64
$b = New-Object byte[] 32; [Security.Cryptography.RNGCryptoServiceProvider]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

```bash
# Linux / macOS
openssl rand -base64 32
```

**凭据密钥轮换**（历史默认密钥已随仓库泄露，凡用过默认值加密的部署必须执行）：

1. 用旧密钥启动一个临时实例（旧密钥仅临时放行于隔离环境），通过凭据导出/查看功能取得明文清单；
2. 生成新密钥并设置 `CREDENTIAL_AES_KEY`，重启正式实例；
3. 在凭据保管库中逐条重新录入（保存即用新密钥加密），核对无误后销毁明文清单；
4. 视同旧密文已泄露：通知相关人员更换对应系统的真实口令。

经 Nginx 反代时保持 `server.forward-headers-strategy: framework`，后端只监听本机（默认 `server.address=127.0.0.1`），由 Nginx 对外；否则客户端可伪造 `X-Forwarded-For` 绕过手机端 IP 限流。

### 4. 启动后端

```bash
mvn spring-boot:run
# 或
mvn clean package
java -jar target/worklog-0.0.1-SNAPSHOT.jar
```

默认 `http://localhost:8080`。

### 5. 启动前端（开发）

```bash
cd web
npm install
npm run dev
```

默认 `http://localhost:5173`。`/api` 由 Vite 代理到 `8080`。开发机需被手机访问时，`vite.config.js` 已 `host: true`；渠道二维码会尽量写成局域网 IP，避免码里出现 `localhost`。

### 6. 首次登录

脚本**不会**插入管理员账号。在 `user` 表插入一条记录，`username` 建议为 `admin`（启动迁移会把它升为 `ADMIN`）。口令可先写明文，`PasswordMigrationRunner` / 登录路径会升级为 `{bcrypt}`。

管理端：`http://localhost:5173/login`  
手机登记：`http://localhost:5173/m/{渠道编码}`（需先在「登记渠道维护」建渠道）  
我的工单 / 进度查询：`http://localhost:5173/m/query`

## 功能模块

侧栏分五组：日常、数据库运维、合同管理、报表统计、系统管理。菜单隐藏只是体验层，接口仍由服务端收口；直接敲 URL 也会被路由守卫拦下。

### 日常

| 页面 | 路径 | 说明 |
|------|------|------|
| 首页 | `/home` | 统计卡（30 天内待办 / 已逾期 / 进行中 / 即将到期合同）、到期台账（合同 + 付款计划 + 到期/逾期工作合并排序）、进行中任务队列、年度工作量与费用图表 |
| 看板 | `/board` | 按范围看任务；「本科室」「全部科室」分别对应权限点 `board.scopeDept`、`board.scopeAll`。本科室他人记录能否编辑由 `record.editDeptOthers` 决定，删除始终仅本人 |
| 工作记录 | `/work-records` | 记录 CRUD、分类与状态、处理日志、费用、任务转移。分类可带新建模板 |
| 日常巡检 | `/inspection/today` | 按一级分类切换二级检查分组；中间集中展示当前分组的全部检查项，支持正常 / 异常 / 不适用、实测值、异常说明和现场照片；可保存草稿、提交锁定，提交后支持打印和导出 Excel |
| 巡检记录 | `/inspection/records` | 分页查询个人与授权范围内的巡检记录，按日期、状态等条件筛选，查看巡检快照、异常项和附件 |
| 巡检模板维护 | `/inspection/templates` | 维护一级分类、二级检查分组、检查项、巡检要点、数值单位、排序和启停状态；需要 `inspection.manage` |
| 问题受理 | `/tickets` | 待办、派单、回复、完成、退回、归档；可转工作记录 |
| 工单处理 | `/tickets/:id` | 详情（不进侧栏） |

**日常巡检使用流程**：模板管理员先在「巡检模板维护」中创建一级分类和二级检查分组，再把检查项归入对应分组。巡检人员进入「日常巡检」后选择分类和分组，在中间区域逐项选择结果并填写实测值；选择「异常」必须填写异常说明，可上传最多 5 张现场照片，也支持在异常说明框粘贴截图。草稿可以反复保存，提交前会检查所有项目是否填写，提交后内容锁定。已提交记录按提交时的分类、分组、检查项和结果快照展示，不受后续模板修改影响。提交记录支持打印和 Excel 导出，异常项目可在记录详情中查看附件。

### 服务工单（手机端）

| 页面 | 路径 | 说明 |
|------|------|------|
| 登记渠道 | `/ticket-channels` | 一码一渠道，绑定受理科室；停用后旧码立即失效 |
| 手机登记 | `/m/:channelCode` | 免登录；一次性 form token + 多维限流（IP / 渠道 / 手机号）+ 蜜罐 |
| 我的工单 | `/m/query` | 本设备授权工单列表；也支持单号 + 自设 6 位查询密码逐单查询 |
| 工单详情 | `/m/ticket/:ticketNo` | 进度、确认完成、满意度评价 |
| 手机处理（运维） | `/m/handle/:id` | 钉钉推送链接落地页；需登录 + `ticket.manage` + 同科室校验，未登录先跳登录再原路回跳；可受理 / 派单 / 回复（含附图与内部备注）/ 完成 / 退回 / 归档 |

状态由代码枚举固定（不做可编辑字典）：待受理 → 处理中 → 待报修人确认 → 已完成 / 已关闭 / 已退回。报修人超时未确认可由定时任务自动确认（参数配置「工单流转」，默认开启、8 小时，每 5 分钟扫一轮）。工单受理与流转的角色门槛是权限点 `ticket.manage`（内置下限 USER，可调高）。

**设备授权（免查询密码）**：新单提交成功或旧单密码验证通过后，服务端向浏览器下发随机凭证（HttpOnly + SameSite=Strict Cookie，HTTPS 下用 `__Host-` 前缀），库中只存 SHA-256 摘要（`ticket_device_grant`），有效期 365 天、每次访问续期。之后在此浏览器打开「我的工单」即可直接看进度，可逐单「忘记此单」撤销授权。换设备或清除浏览器数据后，仍需单号 + 查询密码找回。

**满意度评价**：工单已完成 / 已关闭且未评价时，报修人在手机端详情页评 1~5 星，可附 ≤255 字留言，仅一次不可改。管理端「报表统计 → 满意度统计」（`/reports/ticket-satisfaction`）看总单数、已评 / 未评、平均分、星级分布与按月趋势；默认本科室，持 `report.deptCross` 可跨科室。

**新工单钉钉推送**（默认关闭）：工单落库成功后经 `TicketCreatedEvent` → `DingTalkNotifyService`（AFTER_COMMIT 监听）推送到钉钉群机器人；推送失败只记日志，不影响提交。开启步骤：

1. 在钉钉运维群「群设置 → 机器人」添加**自定义机器人**，安全设置建议选「加签」，拿到 Webhook 与 SEC 密钥；
2. 配置 Webhook：可在「参数配置 → 工单通知」直接填写（页面掩码显示、留空保留原值，保存即生效），或设环境变量 `TICKET_DINGTALK_WEBHOOK`（必填）、`TICKET_DINGTALK_SECRET`（加签模式必填）、`TICKET_DINGTALK_AT_MOBILES`（要 @ 的手机号，逗号分隔，可空）作兜底——参数页值优先，留空回落环境变量；
3. 已建库执行一次 `sys_config_module.sql` 末尾的「工单通知」补种段（或手工插入 `ticket_notify|dingtalk_enabled`），在「参数配置 → 工单通知」把开关置 1。

注意：Webhook 含 access_token，等同密钥，不进仓库；消息只带单号/标题/科室/紧急程度/地点/报修人姓名与受理时限，**不带电话与查询密码**；服务器需能出站访问 `oapi.dingtalk.com`（HTTPS）；机器人有每分钟 20 条频控，超限消息会被钉钉丢弃并记 warn 日志。

**推送直达手机处理页**：在「参数配置 → 工单通知 → 系统访问地址」（`ticket_notify|base_url`，环境变量 `TICKET_NOTIFY_BASE_URL` 兜底）填系统对外地址（如 `https://ops.example.com`，必须是手机钉钉打得开的域名或院内可达地址，不能写 localhost），消息末尾即附「👉 点此处理该工单」链接，落到 `/m/handle/{工单id}`。链接本身不带任何凭证：首次点开跳登录页、登录后原路回跳；页面数据与操作仍走管理端接口（登录 + `ticket.manage` + 同科室校验）。地址留空则消息维持纯文字提示，不出链接。

**保持登录（免重复登录）**：登录页默认勾选「保持登录」，服务端下发长效凭证 Cookie（`worklog-session`，HTTPS 下 `__Host-worklog-session`；HttpOnly + SameSite=Strict，JS 读不到），库中只存 SHA-256 摘要（`user_login_grant`）。有效期取「参数配置 → 系统基础 → 保持登录天数」（`system|remember_me_days`，默认 30 天，钳制 1~90），每次续期滑动延长——常用手机上隔几天点钉钉链接直接进处理页，不再要求登录。短效 JWT 过期时前端调 `POST /api/auth/refresh` 静默换新 token 并重放原请求，全程无感。退出登录、修改密码、账号被禁用 / 调整角色都会作废凭证（按用户整批删除），共用电脑可在登录页取消勾选。凭证过期或清除浏览器数据后才需要重新登录。

### 数据库运维

| 页面 | 路径 | 门槛 | 说明 |
|------|------|------|------|
| 表结构目录 | `/db-doc/catalog` | 登录可读 | 业务系统 → 数据库用户 → 表三级浏览，ER 关系图，编辑结构 / 手工建表 |
| SQL 分析 | `/db-doc/parse` | `dbDoc.manage` | DDL 脚本解析 / Excel 数据字典导入，增量合并或整库对账 |
| 系统与库用户 | `/db-doc/systems` | `dbDoc.manage` | 业务系统与数据库资产维护（host / port / JDBC URL / 关联凭据） |
| 分析记录 | `/db-doc/list` | 登录可读 | 分析批次列表：来源、归属、新增/变更/未变张数、逐表差异 |
| 文档详情 | `/db-doc/detail/:id` | 登录可读 | 单批次详情（不进侧栏） |
| 常用 SQL | `/sql-snippets` | 登录（仅本人数据） | 个人 SQL 收藏：标题、自填分类、数据库类型、备注；筛选 + 一键复制，不执行 |
| 凭据保管库 | `/credential` | `credential.manage`（ADMIN） | 加密凭据的增删改查、解密查看、分类 / 标签筛选、30 天内到期提醒 |

**DDL 解析**：自动提取表名、字段、索引、注释并生成 ER 关系图，支持 MySQL / Oracle / PostgreSQL / SQL Server / 达梦建表脚本；逐条语句隔离解析，单条不认识的写法只跳过该条并在页面提示，不会整份报错。

**Excel 数据字典导入**：现场拿到的常常不是建表脚本，而是厂商给的《表结构说明.xlsx》。SQL 分析页切到「Excel 数据字典」，下载模板照填，浏览器本地解析成表结构后走同一套增量合并：表名/字段名/类型/长度/可空/默认值/注释/主键/索引名/索引类型逐列识别，合并单元格（表名、库用户只写首行）自动继承，`数据库用户` 列填了就直接归位（和脚本里写 `HIS.USER_INFO` 一个效果），一次最多 500 张表。文件不出本机，后端不引额外依赖。

**增量合并**：重复分析同一张表只更新真正变了的部分（`db_table_doc` 按「库用户 + 表名」唯一），没变只累加被分析次数，变了才写一条 `db_table_version` 历史快照并给出差异摘要（新增/删除/变更了哪一列、哪个索引）；脚本里写了 `用户.表名` 限定名的会按用户各自归位，目录里没有的库用户可在同一系统下自动建档。两种合并方式：增量合并（只增改脚本里出现的表）与整库对账（额外把本次没出现的表标为「疑似下线」，不物理删除）。

**来源留痕**：每支分析批次记 `source_type`（建表脚本 / Excel 数据字典）与 `source_ref`（如「厂商表结构.xlsx（12 张表 / 86 个字段）」），分析记录页标题下直接显示；非脚本来源没有原始 SQL，`source_sql` 允许为空，不会造假文本。「直连采集」为预留来源类型，当前版本未实现。

**历史数据归类**：v1 时代留下来的「未归类」分析记录，在「分析记录」页点『归入目录』选好系统和库用户，就会拿它存过的原始 SQL 重新走一遍合并写进目录；批次列表能直接看到归属、本批新增/变更/未变张数和逐表差异结论，也能一键跳到对应的目录视图。

**人工修订表结构**：已经登进目录的表不再只能靠重导脚本改。「表结构目录」里点『编辑结构』就能改表名、表注释、字段和索引（加字段、删字段、上下调顺序、改类型长度可空默认值注释、勾主键、改索引包含哪些字段），也能用『手工建表』把一张没有脚本的零散表直接登进目录。保存仍走同一套差异判定：真变了才覆盖当前快照并留一条不挂批次的『人工修订』版本，谁改的、改了哪一列查得到；一个字没动就不会多出重复快照。主键只认一个口径——有主键索引就按它的列回写字段标记，只勾了字段则自动合成一条；索引引用了被改名或删除的字段会被当场拦下，不会存半截结构。

**凭据保管库**：AES-256-GCM 加密存储密码/密钥（密文 = Base64(IV ‖ 密文+认证标签)），支持分类、标签、到期日期与过期提醒。仅系统管理员可访问（`credential.manage`，下限 ADMIN）。数据库资产（库用户）可逻辑关联凭据 ID，登记连接信息时不必重复抄口令。

### 合同管理

| 页面 | 路径 | 说明 |
|------|------|------|
| 合同列表 | `/contract/list` | 合同台账与状态流转（启动 / 完成 / 终止 / 续签），支持长期合同 |
| 合同编辑 / 详情 | `/contract/edit`、`/contract/detail/:id` | 不进侧栏 |
| 付款计划 | `/contract/payment/:contractId` | 付款节点：待付款 / 已付款 / 已逾期，到期提醒 |
| 供应商管理 | `/supplier/list` | 供应商编码、联系人；台账维护收口 `supplier.manage`（DEPT_ADMIN），列表对登录用户开放 |

选负责人走 `GET /api/users/roster`（仅 id / 用户名 / 姓名 / 科室），不是员工管理分页接口。

### 报表统计

| 页面 | 路径 | 说明 |
|------|------|------|
| 工作量统计 | `/reports/workload-category` | 按分类、用户、科室统计工作量。跨科室筛选：`report.deptCross` |
| 满意度统计 | `/reports/ticket-satisfaction` | 工单评价汇总、星级分布、按月趋势。跨科室同上 |

### 系统管理

| 页面 | 最低角色（可再收紧） | 说明 |
|------|----------------------|------|
| 科室管理 | ADMIN | 多级树 |
| 员工管理 | ADMIN | 账号增删改、启用停用；不能改自己的角色/状态；系统至少保留一名启用 ADMIN |
| 人员角色设置 | ADMIN | 行内改角色、批量授予；改完对方需重新登录 |
| 工作分类维护 | DEPT_ADMIN | 分类与模板 |
| 登记渠道维护 | DEPT_ADMIN | 二维码 |
| 参数配置 | ADMIN | `sys_config`（上传、限流、工单表单与流转、工单通知、日志级别、审计保留天数等）；不含 permission 分组 |
| 权限设置 | ADMIN（固定） | 见下一节 |
| 操作日志 | ADMIN（固定，不挂权限点） | 操作日志 / 登录日志两个 Tab；按关键词、模块、成败、起止时间筛选；只读不可删改 |

## 角色与权限

三级角色存在 `user.role`，随 JWT 签发；**改角色需对方重新登录**。`GET /api/auth/me` 的 `roleStale` 用于提示旧 token。无 role claim 的旧 token 一律按 `USER`。

| 能力 | USER | DEPT_ADMIN | ADMIN |
|------|------|------------|-------|
| 本人工作记录 | 读写 | 读写 | 读写 |
| 本科室工作记录 | 只读（看板「本科室」） | 默认可改他人、不可删除 | 可改他人 |
| 跨科室（看板「全部」、报表选科室） | ✗ | ✗ | ✓ |
| 工作分类 / 登记渠道 | 只读 | 可维护 | 可维护 |
| 供应商台账 / 数据库文档维护 | 只读 | 可维护 | 可维护 |
| 常用 SQL | 仅本人 | 仅本人 | 仅本人 |
| 科室 / 员工与角色 / 参数 / 权限页 / 操作日志 | ✗ | ✗ | ✓ |
| 凭据保管库（含解密明文） | ✗ | ✗ | ✓ |

两层收口不要混用：

1. **接口门槛**：`@RequireRole(最低角色)`，语义是「不低于」；可再挂 `permission`。不写注解 = 任意登录用户。公开接口只有登录、静态资源、`/m/**`、`/api/public/**`。
2. **数据行级**：`DataScope` 判断这条记录能不能看 / 改。常见模式：读放宽、写收紧。

「权限设置」只调整**已经存在的收口点**要多高的角色，不能凭空开门。每个权限点有内置下限 `floor`，配置更松会被 `clamp()` 抬回，响应里的 `adjusted` 会标明。存储复用 `sys_config`（`config_group = permission`）。读库失败回落内置下限。改完服务端立即生效，其他人已打开的页面需刷新。

| 权限点 | 内置下限 | 控制内容 |
|--------|----------|----------|
| `user.manage` | ADMIN | 员工与角色 |
| `dept.manage` | ADMIN | 科室 |
| `sysConfig.manage` | ADMIN | 参数配置 |
| `credential.manage` | ADMIN | 凭据保管库（列表、解密、增删改） |
| `supplier.manage` | DEPT_ADMIN | 供应商台账维护（新建/修改/删除/启停及联系人） |
| `dbDoc.manage` | DEPT_ADMIN | 数据库文档维护（导入/保存/删除、业务系统与数据库资产） |
| `permission.manage` | ADMIN（不可调） | 权限设置本身 |
| `workCategory.manage` | DEPT_ADMIN | 工作分类 |
| `ticketChannel.manage` | DEPT_ADMIN | 登记渠道 |
| `ticket.manage` | USER | 工单受理与流转、转工作记录 |
| `board.scopeDept` | USER | 看板/列表「本科室」 |
| `board.scopeAll` | ADMIN | 「全部科室」 |
| `report.deptCross` | ADMIN | 报表跨科室（工作量与满意度） |
| `record.editDeptOthers` | DEPT_ADMIN | 编辑本科室他人记录 |
| `inspection.manage` | DEPT_ADMIN | 日常巡检模板的一级分类、二级分组和检查项维护 |

操作日志门槛固定 ADMIN，**不参与配置**，不允许被调低。

清单以 `security/Permission.java` 为准。前端用 `web/src/utils/auth.js` 的 `can(权限点, [内置下限])` 画菜单和按钮；配置拉失败时退回声明的下限。

相关接口：`GET /api/permissions`（登录可读）、`PUT /api/permissions`、`POST /api/permissions/reset`。角色接口：`GET /api/users/role-page`、`GET /api/users/role-summary`、`PUT /api/users/{id}/role`、`PUT /api/users/roles/batch`。保护逻辑在 `UserRoleGuard`。

不变量单测：`PermissionTest`、`DataScopeTest`、`UserRoleGuardTest`，以及工单（`Ticket*Test`）、审计（`Audit*Test` / `OpLog*Test`）、数据库文档（`Db*Test` / `SqlParseServiceTest` / `TableSchemaDifferTest`）、凭据（`Credential*Test`）、常用 SQL（`SqlSnippet*Test`）等。改枚举后若测试报数量不一致，同步本节表格。

```bash
mvn test
```

## 项目结构

```
worklog/
├── deploy/                            # 发布脚本与 Nginx 配置（见「生产部署」）
├── docs/screenshots/                  # README 截图
├── src/main/java/com/zjl/worklog/
│   ├── audit/                         # 操作日志、登录日志、保留期清理
│   ├── auth/                          # 登录、/auth/me、验证码与登录防护
│   ├── common/                        # 统一响应与异常
│   ├── config/                        # 系统参数 sys_config、运行期日志级别
│   ├── contract/                      # 合同与付款计划
│   ├── credential/                    # 凭据保管库、AES-256-GCM 加密
│   ├── dbdoc/                         # 数据库文档：DDL 解析、Excel 数据字典、三级目录、增量合并、版本留痕
│   ├── dept/                          # 科室
│   ├── inspection/                    # 日常巡检模板、巡检单、异常附件与记录查询
│   ├── oss/                           # OSS 直传、签名 URL、访客 policy、上传登记与删除门槛
│   ├── security/                      # JWT、角色、权限、CORS、SPA 兜底、口令迁移
│   ├── sqlsnippet/                    # 个人常用 SQL（按 created_by 收口）
│   ├── supplier/                      # 供应商
│   ├── ticket/                        # 服务工单、公开登记、渠道、限流、设备授权、满意度、钉钉推送、定时确认
│   ├── user/                          # 员工与角色
│   └── work/                          # 工作记录、分类、看板统计
├── src/main/resources/
│   ├── application.yml.example        # 配置模板
│   ├── db/                            # 分模块 SQL
│   └── mapper/                        # MyBatis XML
├── src/test/java/                     # 权限、工单、审计、数据库文档、凭据等单测
├── web/
│   ├── src/api/                       # 接口封装（baseURL 为 /api）
│   ├── src/components/
│   ├── src/router/                    # 管理端 + /m 公开路由
│   ├── src/utils/                     # 权限、OSS、工单表单校验等
│   └── src/views/                     # 管理端页面；views/m 为手机 H5
└── pom.xml
```

Vue Router 为 History 模式。同进程托管前端时，`SpaFallbackController` 把无后缀路径转到 `index.html`，`/api/**` 不会被当成页面。前端由 Nginx 单独发布时，history 回退应在 Nginx 配置。

## 生产部署

`deploy/` 目录提供发布脚本与 Nginx 配置模板：

| 文件 | 用途 |
|------|------|
| `release-web.ps1` | 前端发布：`npm ci` + `vite build`，把 `dist` 镜像同步到 Nginx 站点根目录（支持网络路径） |
| `nginx-worklog.conf` | 80 端口示例：静态直发 + `/api` 反代 `127.0.0.1:8080` + history 回退 |
| `nginx-worklog-ssl.conf` | 443 HTTPS 模板（完整链证书） |

后端独立发布：`mvn clean package` 后运行 `java -jar target/worklog-0.0.1-SNAPSHOT.jar`，保持只监听 `127.0.0.1`，由 Nginx 对外。手机端设备授权 Cookie 在 HTTPS 下使用 `__Host-` 前缀，建议生产启用 HTTPS。

## 配置要点

模板：`src/main/resources/application.yml.example`。敏感项只走环境变量。

```yaml
server:
  port: 8080
  address: ${SERVER_ADDRESS:127.0.0.1}
  forward-headers-strategy: framework

spring:
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/work_log_system?...
    username: ${MYSQL_PROD_USER:}
    password: ${MYSQL_PROD_PASS:}
  servlet:
    multipart:
      max-file-size: 5MB          # 生产可按拍照原图调大；参数配置页也可调
      max-request-size: 30MB

jwt:
  secret: ${JWT_SECRET:}          # 必填，启动校验
  expire-seconds: 28800           # 8 小时；过期前端 401 回登录

credential:
  aes-key: ${CREDENTIAL_AES_KEY:} # 必填，Base64 的 32 字节；启动校验

cors:
  allowed-origins: ${CORS_ALLOWED_ORIGINS:}

aliyun.oss:                       # AccessKey 仅环境变量
ticket.rate:                      # 手机登记防刷；也可被 sys_config 覆盖
ticket.notify.dingtalk:           # 钉钉推送兜底；参数页「工单通知」值优先
logging.level:                    # 启动默认 INFO；运行期在「参数配置 → 日志级别」改，立刻生效
```

前端开发不写死后端绝对地址。生产同域时继续用相对路径 `/api`。

## 常见问题

**数据库连不上**  
确认 MySQL 已启动、库名与账号正确。应用与库同机时用 `127.0.0.1`，不要用公网 IP 回连。

**启动失败：jwt.secret 未配置**  
设置 `JWT_SECRET`（≥32 字符，且不能是 `change-me` 前缀）。

**启动失败：凭据密钥未配置或被拒绝**  
设置 `CREDENTIAL_AES_KEY` 为新生成的 Base64 32 字节随机值；历史泄露的默认值会被启动校验直接拒绝。

**Token 过期**  
默认 8 小时。可改 `jwt.expire-seconds` 或参数配置里的登录有效期；改完需重新登录。

**前端调不到后端**  
开发：后端 8080、前端 5173，代理 `/api`。生产：同域或配置 `CORS_ALLOWED_ORIGINS`。看浏览器控制台与 Network。

**直接打开 `/work-records` 或 `/m/xxx` 404**  
History 路由需要 SPA 回退（后端 `SpaFallbackController` 或 Nginx `try_files`）。

**上传失败**  
检查 OSS 环境变量、Bucket、权限与网络。手机原图较大时确认 multipart 与参数配置中的体积上限。

**手机上看不到「我的工单」**  
设备授权绑定浏览器：换设备、换浏览器或清除站点数据后授权失效，用单号 + 查询密码重新验证即可再次授权。

**改了角色菜单没变**  
对方必须重新登录。权限点改完，已打开页面刷新一次。

**找不到主类 `WorklogApplication`**

```bash
mvn clean package
```

## 安全建议

- 生产用环境变量提供 JWT、数据库、OSS、凭据密钥；不要把真实 `application.yml` 提交进库
- 后端若信任转发头，只应监听本机并由反向代理对外
- 公开登记接口依赖限流与一次性 form token，不要把渠道密钥打进二维码
- 钉钉 Webhook 等同密钥：参数页掩码显示或走环境变量，不进仓库
- 审计日志保留不少于 180 天（等保 2.0）；定期备份 MySQL；依赖保持更新

## 开发约定

- 后端统一 `ApiResponse`；业务错误走全局异常处理
- 新增前端一级路径时，确认 Security 放行列表（公开页）或登录守卫（管理页）
- 新增权限点：改 `Permission` 枚举、权限页会自动列出，并补单测数量
- 提交说明建议：`feat` / `fix` / `docs` / `refactor` / `test` / `chore`

```bash
git commit -m "feat: 工单超时自动确认"
```

## 许可证与反馈

MIT License。问题与建议请提 [Issue](https://github.com/zhuangjl945/worklogApp/issues)。
