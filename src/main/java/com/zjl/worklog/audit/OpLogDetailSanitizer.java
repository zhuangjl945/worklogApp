package com.zjl.worklog.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 把请求参数整理成可以落库的「参数摘要」：敏感字段脱敏、超长截断。
 *
 * <p>审计要能回答「他当时提交了什么」，但日志表不该成为第二个泄密点：
 * 口令、密钥、验证码一律替换成 ***，凭据保管库的密文字段也一样——
 * 密文虽然加了密，也没必要在日志里再存一份。
 */
final class OpLogDetailSanitizer {

    /** 命中即脱敏的字段名（不区分大小写、包含匹配） */
    private static final Pattern SENSITIVE_KEY = Pattern.compile(
            "(?i)(password|passwd|secret|token|captcha|cipher|encrypted|privatekey|accesskey)");

    /** detail 列宽 1000，留出省略号余量 */
    static final int MAX_DETAIL = 990;

    private OpLogDetailSanitizer() {
    }

    /**
     * @param queryString 原始查询串（可为 null）
     * @param body        已被控制器读过的请求体缓存（可能为空数组）
     * @param contentType 请求 Content-Type（可为 null）
     * @return 摘要文本；没有任何参数时返回 null
     */
    static String build(String queryString, byte[] body, String contentType, ObjectMapper mapper) {
        ObjectNode root = mapper.createObjectNode();

        if (queryString != null && !queryString.isBlank()) {
            ObjectNode query = root.putObject("query");
            for (String pair : queryString.split("&")) {
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq);
                String val = eq < 0 ? "" : pair.substring(eq + 1);
                key = decode(key);
                val = decode(val);
                query.put(key, sensitive(key) ? "***" : val);
            }
        }

        if (body != null && body.length > 0) {
            String type = contentType == null ? "" : contentType.toLowerCase();
            if (type.contains("multipart/")) {
                // 文件上传只记类型，不缓存文件内容
                root.put("body", "[文件上传]");
            } else if (type.contains("application/x-www-form-urlencoded")) {
                ObjectNode form = root.putObject("body");
                for (String pair : new String(body, StandardCharsets.UTF_8).split("&")) {
                    int eq = pair.indexOf('=');
                    String key = decode(eq < 0 ? pair : pair.substring(0, eq));
                    String val = decode(eq < 0 ? "" : pair.substring(eq + 1));
                    form.put(key, sensitive(key) ? "***" : val);
                }
            } else {
                try {
                    JsonNode node = mapper.readTree(body);
                    mask(node);
                    maskSysConfigSecrets(node);
                    root.set("body", node);
                } catch (Exception e) {
                    // 不是合法 JSON（或超出缓存被截断）：只记长度，不存原文，避免把口令原样落库
                    root.put("body", "[非JSON内容 " + body.length + " 字节]");
                }
            }
        }

        if (root.isEmpty()) {
            return null;
        }
        String text = root.toString();
        return text.length() <= MAX_DETAIL ? text : text.substring(0, MAX_DETAIL) + "…";
    }

    /** 递归脱敏：对象字段名命中敏感词就整个替换，数组逐项下钻 */
    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> entry = it.next();
                if (sensitive(entry.getKey())) {
                    obj.put(entry.getKey(), "***");
                } else {
                    mask(entry.getValue());
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                mask(child);
            }
        }
    }

    private static boolean sensitive(String key) {
        return key != null && SENSITIVE_KEY.matcher(key).find();
    }

    /**
     * 参数配置保存体里的敏感值：字段名是通用的 configValue，键名敏感词命中不了。
     * 单条新增按 configGroup/configKey 精确定位；批量保存（[{id,configValue}] 无组键信息）
     * 按凭证特征识别——这两个键的合法值必含 access_token= 或以 SEC 开头（保存校验强制），
     * 普通参数（限流数字、日志级别等）的审计明细不受影响。
     */
    private static void maskSysConfigSecrets(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            if (!obj.has("configValue")) {
                return;
            }
            String group = obj.path("configGroup").asText("");
            String key = obj.path("configKey").asText("");
            boolean secretKey = "ticket_notify".equals(group)
                    && ("dingtalk_webhook".equals(key) || "dingtalk_secret".equals(key));
            String value = obj.path("configValue").asText("");
            boolean credentialLike = value.contains("access_token=") || value.startsWith("SEC");
            boolean batchItem = !obj.has("configGroup") && obj.has("id");
            if (secretKey || (batchItem && credentialLike)) {
                obj.put("configValue", "***");
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                maskSysConfigSecrets(child);
            }
        }
    }

    private static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return raw;
        }
    }
}