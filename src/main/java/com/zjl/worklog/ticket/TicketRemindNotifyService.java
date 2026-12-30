package com.zjl.worklog.ticket;

import com.zjl.worklog.config.SysConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 超时未受理的催办推送（钉钉群机器人）。
 *
 * <p>与 {@link DingTalkNotifyService} 共用同一个机器人（Webhook/加签/开关都在「参数配置 → 工单通知」），
 * 但触发方不同：新工单通知由提交事务的 AFTER_COMMIT 事件驱动，催办由 {@link TicketScheduler}
 * 定时扫描驱动。推送权已由 {@code claimRemind} 的 CAS 抢占，这里只管发，不再做并发判断。
 *
 * <p>沿用新工单通知的三条铁律：失败只记日志绝不上抛；Webhook 只认官方域名；
 * 消息只带受理摘要，不带电话/查询密码。钉钉每分钟 20 条的频控同样适用——
 * 每轮催办条数在 TicketService 里封顶，撞限流如实记 warn，不做重试风暴。
 */
@Service
public class TicketRemindNotifyService {

    private static final Logger log = LoggerFactory.getLogger(TicketRemindNotifyService.class);

    /** 催办升级开关：催满上限仍未受理时，最后一条 @所有人；默认关闭（太吵，按需开） */
    public static final String KEY_REMIND_AT_ALL = "remind_at_all_enabled";

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final SysConfigService sysConfig;
    private final DingTalkNotifyService dingTalk;

    public TicketRemindNotifyService(SysConfigService sysConfig, DingTalkNotifyService dingTalk) {
        this.sysConfig = sysConfig;
        this.dingTalk = dingTalk;
    }

    /**
     * 推送一条催办。任何配置缺失/推送失败都只记日志，返回是否真正发出（供调用方写准日志文案）。
     *
     * @param attempt   本次是第几次催办（1 起）
     * @param maxCount  催办次数上限；attempt 达到上限且升级开关打开时 @所有人
     */
    public boolean sendRemind(Long ticketId, String ticketNo, String title, String bizDeptName,
                              String urgencyName, String location, String contactName,
                              LocalDateTime dueTime, int attempt, int maxCount) {
        try {
            if (!dingTalk.pushEnabled()) {
                return false;
            }
            boolean escalate = attempt >= maxCount
                    && sysConfig.getBoolean(DingTalkNotifyService.CONFIG_GROUP, KEY_REMIND_AT_ALL, false);
            Map<String, Object> body = buildRemindMarkdown(ticketId, ticketNo, title, bizDeptName,
                    urgencyName, location, contactName, dueTime, attempt, maxCount, escalate);
            return dingTalk.sendQuietly(body, ticketNo);
        } catch (Exception ex) {
            // 催办失败不影响业务：抢占计数已落库，最多损失这一条消息，等下一轮或人工兜底
            log.warn("工单 {} 催办推送失败：{}", ticketNo, ex.getMessage());
            return false;
        }
    }

    /**
     * 组装催办 markdown：标题标明第几次催办与超时时长，字段口径与新工单通知一致（不带敏感项）。
     * 最后一次且升级开关打开时 @所有人；其余 @ 配置的受理人手机号（没配则不 @）。
     */
    Map<String, Object> buildRemindMarkdown(Long ticketId, String ticketNo, String title, String bizDeptName,
                                            String urgencyName, String location, String contactName,
                                            LocalDateTime dueTime, int attempt, int maxCount, boolean escalate) {
        StringBuilder text = new StringBuilder();
        text.append("### ⏰ 工单超时未受理（第 ").append(attempt).append('/').append(maxCount).append(" 次催办）\n\n")
                .append("**单号**：").append(ticketNo).append("\n\n")
                .append("**问题**：").append(abbreviate(title, 120)).append("\n\n");
        if (StringUtils.hasText(bizDeptName)) {
            text.append("**报修科室**：").append(bizDeptName).append("\n\n");
        }
        if (StringUtils.hasText(urgencyName)) {
            text.append("**紧急程度**：").append(urgencyName).append("\n\n");
        }
        if (StringUtils.hasText(location)) {
            text.append("**地点**：").append(location).append("\n\n");
        }
        if (StringUtils.hasText(contactName)) {
            text.append("**报修人**：").append(contactName).append("\n\n");
        }
        if (dueTime != null) {
            text.append("**最晚受理**：").append(dueTime.format(TIME_FMT))
                    .append("（已超时 ").append(spanText(overdueMinutes(dueTime))).append("）\n\n");
        }
        String url = DingTalkNotifyService.handleUrl(dingTalk.effectiveBaseUrl(), ticketId);
        if (url != null) {
            text.append("[👉 点此处理该工单](").append(url).append(")\n\n");
        }
        if (escalate) {
            text.append("已多次催办仍无人受理，请科室负责人协调处理。");
        } else {
            text.append("请尽快受理；超时未受理将持续催办。");
        }

        List<String> mobiles = DingTalkNotifyService.parseMobiles(dingTalk.atMobilesValue());
        Map<String, Object> at = new LinkedHashMap<>();
        if (escalate) {
            at.put("isAtAll", true);
        } else {
            if (!mobiles.isEmpty()) {
                // 钉钉要求正文里同时出现 @手机号 才会真正高亮提醒
                text.append("\n\n");
                for (String m : mobiles) {
                    text.append("@").append(m).append(" ");
                }
            }
            at.put("atMobiles", mobiles);
            at.put("isAtAll", false);
        }

        Map<String, Object> markdown = new LinkedHashMap<>();
        markdown.put("title", "催办 " + ticketNo + "（第" + attempt + "次）");
        markdown.put("text", text.toString());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("msgtype", "markdown");
        body.put("markdown", markdown);
        body.put("at", at);
        return body;
    }

    /** 已超时多少分钟（下限 0）；dueTime 为空按 0 */
    static long overdueMinutes(LocalDateTime dueTime) {
        if (dueTime == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(dueTime, LocalDateTime.now()).toMinutes());
    }

    /** 分钟数转「X小时Y分钟」这类念得出口的时长 */
    static String spanText(long minutes) {
        if (minutes < 60) {
            return minutes + " 分钟";
        }
        long hours = minutes / 60;
        long rest = minutes % 60;
        return rest == 0 ? hours + " 小时" : hours + " 小时 " + rest + " 分钟";
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
