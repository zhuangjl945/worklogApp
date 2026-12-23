package com.zjl.worklog.audit;

import com.zjl.worklog.audit.mapper.LoginLogMapper;
import com.zjl.worklog.audit.mapper.OpLogMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** 审计日志映射文件：能解析、接口方法都有语句、清理必须分批 */
class AuditMapperXmlTest {

    @Test
    @DisplayName("两张表的映射文件都能解析，接口方法都有语句")
    void everyMapperMethodHasStatement() {
        assertMapper(OpLogMapper.class, "mapper/OpLogMapper.xml");
        assertMapper(LoginLogMapper.class, "mapper/LoginLogMapper.xml");
    }

    @Test
    @DisplayName("清理语句带 LIMIT 分批，时间筛选齐全")
    void purgeIsBatchedAndFiltersExist() throws Exception {
        for (String resource : new String[]{"mapper/OpLogMapper.xml", "mapper/LoginLogMapper.xml"}) {
            String xml;
            try (InputStream in = AuditMapperXmlTest.class.getClassLoader().getResourceAsStream(resource)) {
                assertNotNull(in, "找不到映射文件：" + resource);
                xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertTrue(xml.contains("LIMIT 5000"), "清理必须分批删：" + resource);
            assertTrue(xml.contains("beginTime"), "要能按开始时间筛：" + resource);
            assertTrue(xml.contains("endTime"), "要能按结束时间筛：" + resource);
            assertTrue(xml.contains("real_name LIKE"), "关键字要能搜姓名：" + resource);
        }
    }

    private static void assertMapper(Class<?> mapper, String resource) {
        Configuration configuration = new Configuration();
        try (InputStream in = AuditMapperXmlTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "找不到映射文件：" + resource);
            new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
        } catch (Exception e) {
            fail("映射文件解析失败：" + resource + "，" + e.getMessage());
        }
        for (Method method : mapper.getDeclaredMethods()) {
            String id = mapper.getName() + "." + method.getName();
            assertTrue(configuration.hasStatement(id, false), "缺少语句：" + id);
        }
    }
}