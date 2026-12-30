package com.zjl.worklog.ticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.config.SysConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新工单钉钉群机器人通知。
 *
 * <p>三条铁律，改动前先读：
 * <ul>
 *   <li><b>只在事务提交后发</b>（AFTER_COMMIT）：工单还没落库成功就通知，等于让受理人扑空；
 *       更不能在事务内同步调外网——推送一慢就拖住提交事务，推送一抛异常就把工单本身回滚掉。</li>
 *   <li><b>失败只记日志，绝不向上抛</b>：钉钉不可达、被限流、密钥配错，都不该影响报修人提交。</li>
 *   <li><b>Webhook 含 access_token，等同密钥</b>：可在参数页维护（页面掩码显示、留空保留原值），
 *       环境变量 TICKET_DINGTALK_WEBHOOK / TICKET_DINGTALK_SECRET 作兜底；不进仓库；
 *       日志里任何情况下不打完整 URL。</li>
 * </ul>
 *
 * <p>监听方法在提交线程上同步执行（项目未开 @EnableAsync，不为一个通知引入全局异步池），
 * 因此 HTTP 超时收得很紧（连接 3 秒 / 响应 5 秒）：最坏给提交请求增加几秒延迟，而不是无限等。
 * 后续若通知渠道变多、耗时变长，再抽独立线程池不迟。
 *
 * <p>钉钉自定义机器人有每分钟 20 条的频控，超限返回错误码（消息被丢弃）。
 * 医院报修高峰若撞上限流，这里如实记 warn 日志，不做重试风暴；受理台始终是兜底的事实来源。
 */
@Service
public class DingTalkNotifyService {

    private static final Logger log = LoggerFactory.getLogger(DingTalkNotifyService.class);

    /** 参数配置分组：工单通知（开关与 Webhook/加签密钥，页面可改，保存即生效） */
    public static final String CONFIG_GROUP = "ticket_notify";
    /** 钉钉推送开关，1=开启 / 0=关闭；默认关闭，配好 Webhook 再打开 */
    public static final String KEY_DINGTALK_ENABLED = "dingtalk_enabled";
    /** 机器人 Webhook 参数键；页面值优先，留空回落环境变量 */
    public static final String KEY_DINGTALK_WEBHOOK = "dingtalk_webhook";
    /** 加签密钥参数键；页面值优先，留空回落环境变量 */
    public static final String KEY_DINGTALK_SECRET = "dingtalk_secret";
    /** 系统对外访问地址参数键；配了才在消息里附「手机处理页」直达链接，留空回落环境变量 */
    public static final String KEY_BASE_URL = "base_url";

    /** 官方机器人接口前缀；只接受这个域名，防把工单数据发到任意外部地址 */
    public static final String WEBHOOK_PREFIX = "https://oapi.dingtalk.com/robot/send?access_token=";

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final SysConfigService sysConfig;
    private final ObjectMapper objectMapper;

    /**
     * 机器人 Webhook 完整地址（含 access_token），环境变量兜底；参数页 dingtalk_webhook 优先。
     * 两者都空 = 不推送（即使参数页开关误开也不发）。
     */
    @Value("${ticket.notify.dingtalk.webhook:}")
    private String webhook;

    /** 加签密钥（SEC 开头），环境变量兜底；参数页 dingtalk_secret 优先。选关键词/IP 白名单则留空 */
    @Value("${ticket.notify.dingtalk.secret:}")
    private String secret;

    /** @ 的手机号，逗号分隔；留空不 @。也可在消息里用 @所有人（不建议，太吵） */
    @Value("${ticket.notify.dingtalk.at-mobiles:}")
    private String atMobiles;

    /**
     * 系统对外访问地址（如 https://ops.example.com），环境变量兜底；参数页 base_url 优先。
     * 配了才在消息末尾附手机处理页直达链接；留空则维持纯文字提示。
     * 必须是手机钉钉里真正打得开的地址（公网域名或院内可达地址），不能写 localhost。
     */
    @Value("${ticket.notify.base-url:}")
    private String baseUrl;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public DingTalkNotifyService(SysConfigService sysConfig, ObjectMapper objectMapper) {
        this.sysConfig = sysConfig;
        this.objectMapper = objectMapper;
    }

    /** 新工单事件入口：提交事务成功落库后才会走到这里 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTicketCreated(TicketCreatedEvent event) {
        try {
            if (!sysConfig.getBoolean(CONFIG_GROUP, KEY_DINGTALK_ENABLED, false)) {
                return;
            }
            String effectiveWebhook = effectiveWebhook();
            if (!StringUtils.hasText(effectiveWebhook)) {
                log.warn("钉钉推送已开启但未配置 Webhook（参数页或环境变量 TICKET_DINGTALK_WEBHOOK），本条工单 {} 未推送",
                        event.ticketNo());
                return;
            }
            if (!effectiveWebhook.startsWith(WEBHOOK_PREFIX)) {
                log.error("钉钉 Webhook 不是官方机器人地址，拒绝发送（工单 {}）", event.ticketNo());
                return;
            }
            send(buildMarkdown(event), event.ticketNo(), effectiveWebhook, effectiveSecret());
        } catch (Exception ex) {
            // 通知失败不影响业务：只留日志，等运维看日志补配置
            log.warn("工单 {} 钉钉推送失败：{}", event.ticketNo(), ex.getMessage());
        }
    }

    /**
     * 推送链路是否可用：开关打开 + Webhook 已配且是官方域名。
     * 新工单通知与超时催办共用这一份判定，配置缺失时都静默跳过。
     */
    boolean pushEnabled() {
        if (!sysConfig.getBoolean(CONFIG_GROUP, KEY_DINGTALK_ENABLED, false)) {
            return false;
        }
        String effectiveWebhook = effectiveWebhook();
        return StringUtils.hasText(effectiveWebhook) && effectiveWebhook.startsWith(WEBHOOK_PREFIX);
    }

    /**
     * 静默发送一条已组装好的消息（供超时催办复用同一机器人）。
     * HTTP 非 200、errcode!=0（限流/签名错等）与异常都只记日志，返回是否真正送达。
     */
    boolean sendQuietly(Map<String, Object> body, String ticketNo) {
        try {
            return send(body, ticketNo, effectiveWebhook(), effectiveSecret());
        } catch (Exception ex) {
            log.warn("工单 {} 钉钉推送失败：{}", ticketNo, ex.getMessage());
            return false;
        }
    }

    /** 运行期 @ 手机号原始配置（环境变量注入），催办消息复用同一份名单 */
    String atMobilesValue() {
        return atMobiles;
    }

    /** 运行期 Webhook：参数页值优先，留空回落环境变量（快照缓存，保存即生效） */
    String effectiveWebhook() {
        return sysConfig.getString(CONFIG_GROUP, KEY_DINGTALK_WEBHOOK, webhook);
    }

    /** 运行期加签密钥：参数页值优先，留空回落环境变量 */
    String effectiveSecret() {
        return sysConfig.getString(CONFIG_GROUP, KEY_DINGTALK_SECRET, secret);
    }

    /** 运行期系统访问地址：参数页值优先，留空回落环境变量 */
    String effectiveBaseUrl() {
        return sysConfig.getString(CONFIG_GROUP, KEY_BASE_URL, baseUrl);
    }

    /**
     * 手机处理页直达链接：{base}/m/handle/{工单id}。
     * 只接受 http(s) 地址；未配置或配了别的协议一律返回 null（消息退回纯文字提示），
     * 免得群里出现一条点不开的链接。页面本身仍走登录与同科室校验，链接不带任何凭证。
     */
    static String handleUrl(String baseUrl, Long ticketId) {
        if (!StringUtils.hasText(baseUrl) || ticketId == null) {
            return null;
        }
        String base = baseUrl.trim();
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            return null;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/m/handle/" + ticketId;
    }

    /** 组装 markdown 消息：只带受理需要的摘要，不带电话/查询密码等敏感项 */
    Map<String, Object> buildMarkdown(TicketCreatedEvent e) {
        StringBuilder text = new StringBuilder();
        text.append("### 新工单待受理\n\n")
                .append("**单号**：").append(e.ticketNo()).append("\n\n")
                .append("**问题**：").append(abbreviate(e.title(), 120)).append("\n\n");
        if (StringUtils.hasText(e.bizDeptName())) {
            text.append("**报修科室**：").append(e.bizDeptName()).append("\n\n");
        }
        if (StringUtils.hasText(e.urgencyName())) {
            text.append("**紧急程度**：").append(e.urgencyName()).append("\n\n");
        }
        if (StringUtils.hasText(e.location())) {
            text.append("**地点**：").append(e.location()).append("\n\n");
        }
        if (StringUtils.hasText(e.contactName())) {
            text.append("**报修人**：").append(e.contactName()).append("\n\n");
        }
        if (e.dueTime() != null) {
            text.append("**最晚受理**：").append(e.dueTime().format(TIME_FMT)).append("\n\n");
        }
        String url = handleUrl(effectiveBaseUrl(), e.ticketId());
        if (url != null) {
            // 链接落在手机处理页（/m/handle/{id}）：未登录会先引导登录再原路跳回；页面仍校验同科室权限
            text.append("[👉 点此处理该工单](").append(url).append(")\n\n")
                    .append("也可到管理端「问题受理台」处理。");
        } else {
            text.append("请到管理端「问题受理台」处理。");
        }

        List<String> mobiles = parseMobiles(atMobiles);
        if (!mobiles.isEmpty()) {
            // 钉钉要求正文里同时出现 @手机号 才会真正高亮提醒
            text.append("\n\n");
            for (String m : mobiles) {
                text.append("@").append(m).append(" ");
            }
        }

        Map<String, Object> markdown = new LinkedHashMap<>();
        markdown.put("title", "新工单 " + e.ticketNo());
        markdown.put("text", text.toString());

        Map<String, Object> at = new LinkedHashMap<>();
        at.put("atMobiles", mobiles);
        at.put("isAtAll", false);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("msgtype", "markdown");
        body.put("markdown", markdown);
        body.put("at", at);
        return body;
    }

    /** 手机号列表：逗号/分号/空白分隔都认，去重；不是 11 位数字的项跳过（@ 短号无效） */
    static List<String> parseMobiles(String raw) {
        List<String> out = new ArrayList<>();
        if (!StringUtils.hasText(raw)) {
            return out;
        }
        for (String part : raw.split("[,;，；\\s]+")) {
            String m = part.trim();
            if (m.matches("\\d{11}") && !out.contains(m)) {
                out.add(m);
            }
        }
        return out;
    }

    /** @return 是否真正送达（HTTP 200 且 errcode=0）；失败只记日志不上抛 */
    private boolean send(Map<String, Object> body, String ticketNo, String webhookUrl, String signSecret) throws Exception {
        String url = signedUrl(webhookUrl, signSecret, System.currentTimeMillis());
        String json = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            log.warn("工单 {} 钉钉推送 HTTP {}（消息未送达）", ticketNo, resp.statusCode());
            return false;
        }
        // 钉钉 HTTP 200 不代表成功：errcode!=0 才是真实结果（限流 130101、签名错误 310000 等）
        JsonNode node = objectMapper.readTree(resp.body());
        int errcode = node.path("errcode").asInt(-1);
        if (errcode == 0) {
            log.info("工单 {} 已推送钉钉群", ticketNo);
            return true;
        }
        log.warn("工单 {} 钉钉推送被拒：errcode={} errmsg={}（检查加签密钥/关键词/频控）",
                ticketNo, errcode, node.path("errmsg").asText());
        return false;
    }

    /**
     * 加签：timestamp + "\n" + secret 做 HmacSHA256，Base64 后 URL 编码，拼到查询串。
     * 密钥留空表示机器人用的是关键词或 IP 白名单模式，原样返回。
     */
    static String signedUrl(String webhook, String secret, long timestamp) throws Exception {
        if (!StringUtils.hasText(secret)) {
            return webhook;
        }
        String stringToSign = timestamp + "\n" + secret;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
        String sign = URLEncoder.encode(Base64.getEncoder().encodeToString(signData), StandardCharsets.UTF_8);
        return webhook + "&timestamp=" + timestamp + "&sign=" + sign;
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
