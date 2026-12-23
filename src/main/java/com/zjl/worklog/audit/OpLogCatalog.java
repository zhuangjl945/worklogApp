package com.zjl.worklog.audit;

import org.springframework.util.AntPathMatcher;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 操作日志的「模块 / 动作」目录：HTTP 方法 + 路径模式 → 中文描述。
 *
 * <p>为什么集中登记而不是往每个 Controller 方法上标注解：
 * 目录一份文件就能看全「系统到底记了哪些动作」，评审和补漏都只改这里；
 * 和 Permission 枚举一样是中央清单，新增写接口时照着补一行即可。
 *
 * <p>没登记的路径不会漏记：回落到「按路径首段认模块 + 按 HTTP 方法认动作」，
 * 宁可描述粗一点，也不能让一次写操作在日志里凭空消失。
 */
public final class OpLogCatalog {

    /** 一条登记：方法 + Ant 路径模式 + 模块 + 动作。字面量路径排在变量路径前面。 */
    private record Rule(String method, String pattern, String module, String action) {
    }

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private static final List<Rule> RULES = List.of(
            // --- 认证 ---
            new Rule("POST", "/api/auth/logout", "认证", "退出登录"),

            // --- 系统参数 ---
            new Rule("PUT", "/api/sys-configs/batch", "系统参数", "批量保存参数"),
            new Rule("POST", "/api/sys-configs", "系统参数", "新增参数"),
            new Rule("DELETE", "/api/sys-configs/{id}", "系统参数", "删除参数"),

            // --- 权限设置 ---
            new Rule("PUT", "/api/permissions", "权限设置", "调整权限门槛"),
            new Rule("POST", "/api/permissions/reset", "权限设置", "恢复默认权限"),

            // --- 员工管理 ---
            new Rule("PUT", "/api/users/roles/batch", "员工管理", "批量调整角色"),
            new Rule("POST", "/api/users", "员工管理", "新增员工"),
            new Rule("PUT", "/api/users/{id}/password", "员工管理", "重置密码"),
            new Rule("PUT", "/api/users/{id}/status", "员工管理", "启停账号"),
            new Rule("PUT", "/api/users/{id}/role", "员工管理", "调整角色"),
            new Rule("PUT", "/api/users/{id}", "员工管理", "编辑员工"),

            // --- 科室管理 ---
            new Rule("POST", "/api/depts", "科室管理", "新增科室"),
            new Rule("PUT", "/api/depts/{id}/status", "科室管理", "启停科室"),
            new Rule("PUT", "/api/depts/{id}", "科室管理", "编辑科室"),
            new Rule("DELETE", "/api/depts/{id}", "科室管理", "删除科室"),

            // --- 工作记录 ---
            new Rule("POST", "/api/work/records", "工作记录", "新增记录"),
            new Rule("PUT", "/api/work/records/{id}/status", "工作记录", "变更状态"),
            new Rule("PUT", "/api/work/records/{id}", "工作记录", "编辑记录"),
            new Rule("DELETE", "/api/work/records/{id}", "工作记录", "删除记录"),
            new Rule("POST", "/api/work/records/{id}/logs", "工作记录", "追加日志"),
            new Rule("PUT", "/api/work/records/{recordId}/logs/{logId}", "工作记录", "编辑日志"),
            new Rule("DELETE", "/api/work/records/{recordId}/logs/{logId}", "工作记录", "删除日志"),
            new Rule("POST", "/api/work/records/{id}/expenses", "工作记录", "登记费用"),
            new Rule("PUT", "/api/work/records/{recordId}/expenses/{expenseId}", "工作记录", "编辑费用"),
            new Rule("DELETE", "/api/work/records/{recordId}/expenses/{expenseId}", "工作记录", "删除费用"),

            // --- 任务转移 ---
            new Rule("POST", "/api/work/transfers/records/{recordId}", "任务转移", "发起转移"),
            new Rule("POST", "/api/work/transfers/{id}/accept", "任务转移", "接受转移"),
            new Rule("POST", "/api/work/transfers/{id}/reject", "任务转移", "拒绝转移"),

            // --- 工作分类 ---
            new Rule("POST", "/api/work/categories", "工作分类", "新增分类"),
            new Rule("PUT", "/api/work/categories/{id}", "工作分类", "编辑分类"),
            new Rule("DELETE", "/api/work/categories/{id}", "工作分类", "删除分类"),

            // --- 服务工单 ---
            new Rule("POST", "/api/tickets/{id}/accept", "服务工单", "受理工单"),
            new Rule("POST", "/api/tickets/{id}/assign", "服务工单", "指派工单"),
            new Rule("POST", "/api/tickets/{id}/reply", "服务工单", "回复工单"),
            new Rule("POST", "/api/tickets/{id}/done", "服务工单", "完成工单"),
            new Rule("POST", "/api/tickets/{id}/reject", "服务工单", "退回工单"),
            new Rule("POST", "/api/tickets/{id}/close", "服务工单", "关闭工单"),
            new Rule("POST", "/api/tickets/{id}/to-record", "服务工单", "转工作记录"),

            // --- 登记渠道 ---
            new Rule("POST", "/api/ticket-channels", "登记渠道", "新增渠道"),
            new Rule("PUT", "/api/ticket-channels/{id}", "登记渠道", "编辑渠道"),
            new Rule("POST", "/api/ticket-channels/{id}/status", "登记渠道", "启停渠道"),

            // --- 供应商管理 ---
            new Rule("POST", "/api/supplier", "供应商管理", "新增供应商"),
            new Rule("PUT", "/api/supplier/{id}", "供应商管理", "编辑供应商"),
            new Rule("DELETE", "/api/supplier/{id}", "供应商管理", "删除供应商"),
            new Rule("POST", "/api/supplier/{id}/enable", "供应商管理", "启用供应商"),
            new Rule("POST", "/api/supplier/{id}/disable", "供应商管理", "停用供应商"),
            new Rule("POST", "/api/supplier/{id}/contacts", "供应商管理", "新增联系人"),
            new Rule("DELETE", "/api/supplier/{id}/contacts/{cid}", "供应商管理", "删除联系人"),

            // --- 合同管理 ---
            new Rule("POST", "/api/contract", "合同管理", "新建合同"),
            new Rule("PUT", "/api/contract/{id}/attachments", "合同管理", "更新合同附件"),
            new Rule("PUT", "/api/contract/{id}", "合同管理", "编辑合同"),
            new Rule("DELETE", "/api/contract/{id}", "合同管理", "删除合同"),
            new Rule("POST", "/api/contract/{id}/start", "合同管理", "启动合同"),
            new Rule("POST", "/api/contract/{id}/complete", "合同管理", "完成合同"),
            new Rule("POST", "/api/contract/{id}/terminate", "合同管理", "终止合同"),
            new Rule("POST", "/api/contract/{id}/renew", "合同管理", "续签合同"),
            new Rule("POST", "/api/contract/{contractId}/payment-plan", "合同管理", "新增付款计划"),
            new Rule("POST", "/api/payment-plan/{id}/record", "合同管理", "登记付款"),
            new Rule("PUT", "/api/payment-plan/{id}", "合同管理", "编辑付款计划"),

            // --- 凭据保管库 ---
            new Rule("GET", "/api/credential/{id}/reveal", "凭据保管库", "查看凭据明文"),
            new Rule("POST", "/api/credential", "凭据保管库", "新增凭据"),
            new Rule("PUT", "/api/credential/{id}", "凭据保管库", "编辑凭据"),
            new Rule("DELETE", "/api/credential/{id}", "凭据保管库", "删除凭据"),

            // --- 文件服务（敏感读取，审计 M-3） ---
            new Rule("GET", "/api/oss/file", "文件服务", "下载附件"),

            // --- 数据库文档 ---
            new Rule("POST", "/api/db-doc/systems", "数据库文档", "新建业务系统"),
            new Rule("PUT", "/api/db-doc/systems/{id}", "数据库文档", "编辑业务系统"),
            new Rule("DELETE", "/api/db-doc/systems/{id}", "数据库文档", "删除业务系统"),
            new Rule("POST", "/api/db-doc/databases", "数据库文档", "新建库用户"),
            new Rule("PUT", "/api/db-doc/databases/{id}", "数据库文档", "编辑库用户"),
            new Rule("POST", "/api/db-doc/databases/{id}/toggle", "数据库文档", "启停库用户"),
            new Rule("DELETE", "/api/db-doc/databases/{id}", "数据库文档", "删除库用户"),
            new Rule("POST", "/api/db-doc/tables", "数据库文档", "手工建表"),
            new Rule("PUT", "/api/db-doc/tables/{id}/manual", "数据库文档", "修订表信息"),
            new Rule("PUT", "/api/db-doc/tables/{id}/structure", "数据库文档", "修订表结构"),
            new Rule("DELETE", "/api/db-doc/tables/{id}", "数据库文档", "删除表"),
            new Rule("POST", "/api/db-doc/preview-diff", "数据库文档", "预览合并差异"),
            new Rule("POST", "/api/db-doc/import", "数据库文档", "导入表结构"),
            new Rule("POST", "/api/db-doc/batches/{id}/rearchive", "数据库文档", "归入目录"),
            new Rule("POST", "/api/db-doc/parse", "数据库文档", "解析脚本"),
            new Rule("POST", "/api/db-doc/save", "数据库文档", "保存分析记录"),
            new Rule("DELETE", "/api/db-doc/{id}", "数据库文档", "删除分析记录"),

            // --- 常用 SQL ---
            new Rule("POST", "/api/sql-snippets", "常用SQL", "新增SQL"),
            new Rule("PUT", "/api/sql-snippets/{id}", "常用SQL", "编辑SQL"),
            new Rule("DELETE", "/api/sql-snippets/{id}", "常用SQL", "删除SQL"),

            // --- 文件管理 ---
            new Rule("DELETE", "/api/oss/object", "文件管理", "删除文件"),
            new Rule("POST", "/api/oss/sign-urls", "文件管理", "获取上传签名")
    );

    /** 路径首段 → 模块名，目录没登记时的回落；和 Permission 的分组口径一致 */
    private static String moduleOfSegment(String seg) {
        return switch (seg) {
            case "auth" -> "认证";
            case "sys-configs" -> "系统参数";
            case "permissions" -> "权限设置";
            case "users" -> "员工管理";
            case "depts" -> "科室管理";
            case "work" -> "工作记录";
            case "tickets" -> "服务工单";
            case "ticket-channels" -> "登记渠道";
            case "supplier" -> "供应商管理";
            case "contract", "payment-plan" -> "合同管理";
            case "credential" -> "凭据保管库";
            case "db-doc" -> "数据库文档";
            case "sql-snippets" -> "常用SQL";
            case "oss" -> "文件管理";
            default -> "其他";
        };
    }

    private OpLogCatalog() {
    }

    /** 匹配结果：模块 + 动作。永不为 null。 */
    public record Named(String module, String action) {
    }

    public static Named resolve(String httpMethod, String uri) {
        String method = httpMethod == null ? "" : httpMethod.toUpperCase();
        for (Rule rule : RULES) {
            if (rule.method().equals(method) && MATCHER.match(rule.pattern(), uri)) {
                return new Named(rule.module(), rule.action());
            }
        }
        // 回落：/api/xxx/... 的首段认模块，HTTP 方法认动作
        String[] parts = uri == null ? new String[0] : uri.split("/");
        String seg = parts.length >= 3 ? parts[2] : "";
        String action = switch (method) {
            case "POST" -> "提交";
            case "PUT", "PATCH" -> "修改";
            case "DELETE" -> "删除";
            default -> "执行";
        };
        return new Named(moduleOfSegment(seg), action);
    }

    /** 全部模块名（去重、保持登记顺序），给筛选下拉用 */
    public static List<String> modules() {
        Set<String> set = new LinkedHashSet<>();
        for (Rule rule : RULES) {
            set.add(rule.module());
        }
        return List.copyOf(set);
    }
}