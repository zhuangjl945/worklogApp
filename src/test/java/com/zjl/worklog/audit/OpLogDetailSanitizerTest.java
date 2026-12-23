package com.zjl.worklog.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 参数摘要：敏感字段必须脱敏，超长必须截断，非 JSON 不存原文 */
class OpLogDetailSanitizerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private String build(String query, String body, String type) {
        return OpLogDetailSanitizer.build(query,
                body == null ? null : body.getBytes(StandardCharsets.UTF_8), type, mapper);
    }

    @Test
    @DisplayName("口令、密钥、验证码字段整体替换为 ***，嵌套与数组也覆盖")
    void sensitiveFieldsAreMasked() {
        String json = """
                {"name":"服务器A","password":"p@ss","secretKey":"abc",
                 "captchaCode":"1234","nested":{"newPassword":"x","keep":"ok"},
                 "items":[{"token":"t","label":"l"}]}
                """;
        String detail = build(null, json, "application/json");
        assertFalse(detail.contains("p@ss"));
        assertFalse(detail.contains("abc"));
        assertFalse(detail.contains("1234"));
        assertFalse(detail.contains("\"x\""));
        assertFalse(detail.contains("\"t\""));
        assertTrue(detail.contains("***"));
        assertTrue(detail.contains("ok"));
        assertTrue(detail.contains("服务器A"));
    }

    @Test
    @DisplayName("查询串里的敏感参数同样脱敏")
    void queryIsMasked() {
        String detail = build("keyword=%E5%BC%A0&password=plain", null, null);
        assertFalse(detail.contains("plain"));
        assertTrue(detail.contains("张"));
        assertTrue(detail.contains("***"));
    }

    @Test
    @DisplayName("超长摘要截断到列宽以内")
    void longDetailIsTruncated() {
        String json = "{\"remark\":\"" + "长".repeat(2000) + "\"}";
        String detail = build(null, json, "application/json");
        assertTrue(detail.length() <= 1000);
        assertTrue(detail.endsWith("…"));
    }

    @Test
    @DisplayName("非 JSON 请求体只记长度不存原文；文件上传只记类型")
    void nonJsonBodyIsNotStored() {
        String detail = build(null, "password=plain&x=1", "text/plain");
        assertFalse(detail.contains("plain"));
        assertTrue(detail.contains("字节"));

        String upload = build(null, "--boundary", "multipart/form-data; boundary=x");
        assertTrue(upload.contains("文件上传"));
    }

    @Test
    @DisplayName("表单编码按字段脱敏；没有任何参数时返回 null")
    void formEncodedAndEmpty() {
        String detail = build(null, "username=a&password=plain", "application/x-www-form-urlencoded");
        assertFalse(detail.contains("plain"));
        assertTrue(detail.contains("username"));

        assertNull(build(null, null, null));
        assertNull(build("", "", null));
    }
}