package com.zjl.worklog.audit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 操作日志目录：字面量路径优先于变量路径，未登记的写操作也要有兜底描述 */
class OpLogCatalogTest {

    @Test
    @DisplayName("字面量路径不被变量路径抢走")
    void literalPathsWinOverVariables() {
        // /users/roles/batch 若被 {id}/... 抢先匹配就会记成别的动作
        assertEquals("批量调整角色", OpLogCatalog.resolve("PUT", "/api/users/roles/batch").action());
        assertEquals("重置密码", OpLogCatalog.resolve("PUT", "/api/users/42/password").action());
        assertEquals("调整角色", OpLogCatalog.resolve("PUT", "/api/users/42/role").action());
        assertEquals("编辑员工", OpLogCatalog.resolve("PUT", "/api/users/42").action());
    }

    @Test
    @DisplayName("嵌套资源取到具体动作")
    void nestedResourcesResolve() {
        assertEquals("删除日志", OpLogCatalog.resolve("DELETE", "/api/work/records/12/logs/34").action());
        assertEquals("登记费用", OpLogCatalog.resolve("POST", "/api/work/records/12/expenses").action());
        assertEquals("转工作记录", OpLogCatalog.resolve("POST", "/api/tickets/7/to-record").action());
        assertEquals("删除分析记录", OpLogCatalog.resolve("DELETE", "/api/db-doc/9").action());
        assertEquals("删除表", OpLogCatalog.resolve("DELETE", "/api/db-doc/tables/9").action());
    }

    @Test
    @DisplayName("方法与路径都要匹配，GET 不套用写操作规则")
    void methodMustMatch() {
        // 同一路径的 GET 不应命中 DELETE 规则，落到兜底
        OpLogCatalog.Named named = OpLogCatalog.resolve("GET", "/api/users/42");
        assertEquals("员工管理", named.module());
        assertEquals("执行", named.action());
    }

    @Test
    @DisplayName("未登记的写操作回落到模块 + 方法动作，绝不漏记")
    void unknownWritesFallBack() {
        OpLogCatalog.Named named = OpLogCatalog.resolve("POST", "/api/brand-new/things");
        assertEquals("其他", named.module());
        assertEquals("提交", named.action());

        OpLogCatalog.Named known = OpLogCatalog.resolve("DELETE", "/api/credential/1/reveal");
        assertEquals("凭据保管库", known.module());
        assertEquals("删除", known.action());
    }

    @Test
    @DisplayName("模块清单去重且不为空")
    void modulesAreDistinct() {
        List<String> modules = OpLogCatalog.modules();
        assertFalse(modules.isEmpty());
        assertEquals(modules.size(), modules.stream().distinct().count());
        assertTrue(modules.contains("工作记录"));
        assertTrue(modules.contains("凭据保管库"));
    }
}