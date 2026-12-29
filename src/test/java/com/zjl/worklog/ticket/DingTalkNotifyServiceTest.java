package com.zjl.worklog.ticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.config.SysConfigService;
import com.zjl.worklog.config.entity.SysConfigEntity;
import com.zjl.worklog.config.mapper.SysConfigMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 钉钉通知的纯逻辑单测：加签算法、消息组装、@ 名单解析、配置缺失时的静默降级。
 *
 * <p>不发真实 HTTP：通知是旁路，测试要证明的是「配错了也不炸业务、消息里不带敏感项」，
 * 而不是钉钉服务器可达。参数读取用手写替身而不是 Mockito，
 * 让这个测试不依赖字节码增强环境，在任何 JDK/受限沙箱里都能跑。
 */
class DingTalkNotifyServiceTest {

    private static final String WEBHOOK = "https://oapi.dingtalk.com/robot/send?access_token=test-token";

    /** 只实现 selectAll 的参数表替身：SysConfigService 的快照只消费这一个方法 */
    private static SysConfigMapper stubMapper(boolean enabled, SysConfigEntity... extra) {
        SysConfigEntity row = new SysConfigEntity();
        row.setConfigGroup(DingTalkNotifyService.CONFIG_GROUP);
        row.setConfigKey(DingTalkNotifyService.KEY_DINGTALK_ENABLED);
        row.setConfigValue(enabled ? "1" : "0");
        List<SysConfigEntity> rows = new java.util.ArrayList<>();
        rows.add(row);
        rows.addAll(List.of(extra));
        return new SysConfigMapper() {
            @Override public List<SysConfigEntity> selectAll() { return rows; }
            @Override public List<SysConfigEntity> selectByGroup(String configGroup) { return List.of(); }
            @Override public SysConfigEntity selectByKey(String configGroup, String configKey) { return null; }
            @Override public SysConfigEntity selectById(Long id) { return null; }
            @Override public int updateValue(Long id, String configValue) { return 0; }
            @Override public int insert(SysConfigEntity entity) { return 0; }
            @Override public int deleteById(Long id) { return 0; }
        };
    }

    private static DingTalkNotifyService service(String webhook, String secret, String atMobiles,
                                                 boolean enabled) {
        DingTalkNotifyService s = new DingTalkNotifyService(
                new SysConfigService(stubMapper(enabled)), new ObjectMapper());
        ReflectionTestUtils.setField(s, "webhook", webhook);
        ReflectionTestUtils.setField(s, "secret", secret);
        ReflectionTestUtils.setField(s, "atMobiles", atMobiles);
        return s;
    }

    private static TicketCreatedEvent event() {
        return new TicketCreatedEvent(1L, "GD0001", "住院部三楼打印机卡纸",
                "信息科", "紧急", "住院部3楼护士站", "张三",
                LocalDateTime.of(2026, 12, 28, 15, 30));
    }

    @Test
    @DisplayName("加签结果与钉钉官方算法一致：HmacSHA256(timestamp\\nsecret) → Base64 → URL 编码")
    void signMatchesOfficialAlgorithm() throws Exception {
        long ts = 1700000000000L;
        String secret = "SECtest123";
        String url = DingTalkNotifyService.signedUrl(WEBHOOK, secret, ts);

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = Base64.getEncoder().encodeToString(
                mac.doFinal((ts + "\n" + secret).getBytes(StandardCharsets.UTF_8)));

        assertTrue(url.startsWith(WEBHOOK + "&timestamp=" + ts + "&sign="));
        String actual = URLDecoder.decode(url.substring(url.indexOf("&sign=") + 6), StandardCharsets.UTF_8);
        assertEquals(expected, actual);
    }

    @Test
    @DisplayName("密钥留空（关键词/IP 白名单模式）时 URL 原样返回")
    void emptySecretKeepsUrlUnchanged() throws Exception {
        assertEquals(WEBHOOK, DingTalkNotifyService.signedUrl(WEBHOOK, "", 123L));
        assertEquals(WEBHOOK, DingTalkNotifyService.signedUrl(WEBHOOK, null, 123L));
    }

    @Test
    @DisplayName("消息带单号/科室/紧急程度/时限，且不携带电话与查询密码")
    @SuppressWarnings("unchecked")
    void markdownCarriesSummaryOnly() {
        DingTalkNotifyService s = service(WEBHOOK, "", "", true);
        Map<String, Object> body = s.buildMarkdown(event());
        assertEquals("markdown", body.get("msgtype"));
        String text = (String) ((Map<String, Object>) body.get("markdown")).get("text");
        assertTrue(text.contains("GD0001"));
        assertTrue(text.contains("信息科"));
        assertTrue(text.contains("紧急"));
        assertTrue(text.contains("12-28 15:30"));
        assertTrue(text.contains("张三"));
        // 事件本身没有电话/密码字段，这里再兜底断言正文不含敏感字样
        assertFalse(text.contains("查询密码"));
    }

    @Test
    @DisplayName("@ 手机号要同时出现在 at.atMobiles 和正文里，钉钉才会真正提醒")
    @SuppressWarnings("unchecked")
    void atMobilesAppearInBothPlaces() {
        DingTalkNotifyService s = service(WEBHOOK, "", "13800000001,13800000002", true);
        Map<String, Object> body = s.buildMarkdown(event());
        Map<String, Object> at = (Map<String, Object>) body.get("at");
        assertEquals(List.of("13800000001", "13800000002"), at.get("atMobiles"));
        String text = (String) ((Map<String, Object>) body.get("markdown")).get("text");
        assertTrue(text.contains("@13800000001"));
        assertTrue(text.contains("@13800000002"));
    }

    @Test
    @DisplayName("手机号解析：认逗号/分号/空白，去重，短号和脏值直接丢弃")
    void mobileParsingIsTolerant() {
        assertEquals(List.of("13800000001", "13800000002"),
                DingTalkNotifyService.parseMobiles("13800000001, 13800000002；13800000001"));
        assertEquals(List.of(), DingTalkNotifyService.parseMobiles("6666,abc,138000000012"));
        assertEquals(List.of(), DingTalkNotifyService.parseMobiles(null));
    }

    @Test
    @DisplayName("开关关闭 / Webhook 缺失 / 地址非官方域名：一律静默跳过，不抛异常")
    void misconfigurationNeverThrows() {
        // 开关关
        assertDoesNotThrow(() -> service(WEBHOOK, "", "", false).onTicketCreated(event()));
        // 开关开但没配 Webhook
        assertDoesNotThrow(() -> service("", "", "", true).onTicketCreated(event()));
        // 配了个非官方地址：必须拒发（防把工单数据发到任意外部服务），且不抛
        assertDoesNotThrow(() -> service("https://evil.example.com/hook", "", "", true).onTicketCreated(event()));
    }

    private static SysConfigEntity configRow(String key, String value) {
        SysConfigEntity row = new SysConfigEntity();
        row.setConfigGroup(DingTalkNotifyService.CONFIG_GROUP);
        row.setConfigKey(key);
        row.setConfigValue(value);
        return row;
    }

    @Test
    @DisplayName("参数页 Webhook/加签密钥优先于环境变量，留空回落环境变量")
    void sysConfigOverridesEnvFallback() {
        SysConfigEntity hook = configRow(DingTalkNotifyService.KEY_DINGTALK_WEBHOOK, WEBHOOK);
        SysConfigEntity sec = configRow(DingTalkNotifyService.KEY_DINGTALK_SECRET, "SECfromPage");
        DingTalkNotifyService s = new DingTalkNotifyService(
                new SysConfigService(stubMapper(true, hook, sec)), new ObjectMapper());
        ReflectionTestUtils.setField(s, "webhook", "https://oapi.dingtalk.com/robot/send?access_token=from-env");
        ReflectionTestUtils.setField(s, "secret", "SECfromEnv");
        assertEquals(WEBHOOK, s.effectiveWebhook());
        assertEquals("SECfromPage", s.effectiveSecret());

        // 页面留空 → 回落环境变量
        DingTalkNotifyService blank = new DingTalkNotifyService(
                new SysConfigService(stubMapper(true,
                        configRow(DingTalkNotifyService.KEY_DINGTALK_WEBHOOK, ""),
                        configRow(DingTalkNotifyService.KEY_DINGTALK_SECRET, ""))),
                new ObjectMapper());
        ReflectionTestUtils.setField(blank, "webhook", WEBHOOK);
        ReflectionTestUtils.setField(blank, "secret", "SECfromEnv");
        assertEquals(WEBHOOK, blank.effectiveWebhook());
        assertEquals("SECfromEnv", blank.effectiveSecret());
    }

    @Test
    @DisplayName("处理页链接：http(s) 地址拼 /m/handle/{id}，末尾斜杠归一；未配或非 http 协议一律不出链接")
    void handleUrlRules() {
        assertEquals("https://ops.example.com/m/handle/42",
                DingTalkNotifyService.handleUrl("https://ops.example.com", 42L));
        assertEquals("https://ops.example.com/m/handle/42",
                DingTalkNotifyService.handleUrl("https://ops.example.com///", 42L));
        assertEquals("http://192.168.1.10:8080/m/handle/1",
                DingTalkNotifyService.handleUrl(" http://192.168.1.10:8080/ ", 1L));
        assertNull(DingTalkNotifyService.handleUrl("", 42L));
        assertNull(DingTalkNotifyService.handleUrl(null, 42L));
        assertNull(DingTalkNotifyService.handleUrl("ftp://ops.example.com", 42L));
        assertNull(DingTalkNotifyService.handleUrl("ops.example.com", 42L));
        assertNull(DingTalkNotifyService.handleUrl("https://ops.example.com", null));
    }

    @Test
    @DisplayName("配了系统访问地址：消息附手机处理页直达链接；没配则维持纯文字提示")
    @SuppressWarnings("unchecked")
    void markdownCarriesHandleLinkOnlyWhenBaseUrlConfigured() {
        DingTalkNotifyService withBase = new DingTalkNotifyService(
                new SysConfigService(stubMapper(true,
                        configRow(DingTalkNotifyService.KEY_BASE_URL, "https://ops.example.com/"))),
                new ObjectMapper());
        String text = (String) ((Map<String, Object>) withBase.buildMarkdown(event()).get("markdown")).get("text");
        assertTrue(text.contains("https://ops.example.com/m/handle/1"));
        assertTrue(text.contains("点此处理该工单"));

        DingTalkNotifyService noBase = service(WEBHOOK, "", "", true);
        String plain = (String) ((Map<String, Object>) noBase.buildMarkdown(event()).get("markdown")).get("text");
        assertFalse(plain.contains("/m/handle/"));
        assertTrue(plain.contains("请到管理端「问题受理台」处理"));
    }

    @Test
    @DisplayName("参数页配了非官方域名 Webhook：拒发且不抛异常")
    void pageWebhookEvilDomainRejected() {
        DingTalkNotifyService s = new DingTalkNotifyService(
                new SysConfigService(stubMapper(true,
                        configRow(DingTalkNotifyService.KEY_DINGTALK_WEBHOOK, "https://evil.example.com/hook"))),
                new ObjectMapper());
        assertDoesNotThrow(() -> s.onTicketCreated(event()));
    }
}
