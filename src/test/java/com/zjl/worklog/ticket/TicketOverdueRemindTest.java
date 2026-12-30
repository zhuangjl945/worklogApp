package com.zjl.worklog.ticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.config.SysConfigService;
import com.zjl.worklog.config.entity.SysConfigEntity;
import com.zjl.worklog.config.mapper.SysConfigMapper;
import com.zjl.worklog.dept.mapper.DeptMapper;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import com.zjl.worklog.ticket.entity.ServiceTicketLogEntity;
import com.zjl.worklog.ticket.mapper.ServiceTicketLogMapper;
import com.zjl.worklog.ticket.mapper.ServiceTicketMapper;
import com.zjl.worklog.ticket.mapper.TicketChannelMapper;
import com.zjl.worklog.user.mapper.UserMapper;
import com.zjl.worklog.work.mapper.WorkCategoryMapper;
import com.zjl.worklog.work.mapper.WorkRecordMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 超时催办的纯逻辑单测：开关/名单/间隔上限的读取与钳制、CAS 抢占失败即跳过、
 * 催办次数与日志留痕、消息组装（含催满升级 @所有人）。
 *
 * <p>不发真实 HTTP、不连数据库：mapper 用 Mockito 替身，参数读取用手写 SysConfigMapper 替身
 * （与 DingTalkNotifyServiceTest 同一套路），证明的是「并发抢不到就不推、配置改坏不炸业务」。
 */
class TicketOverdueRemindTest {

    // ------------------------------------------------------------ 替身与构造

    /** 可变行的参数表替身：selectAll 供 SysConfigService 快照，selectByGroup 供紧急度配置加载 */
    private static SysConfigMapper stubMapper(List<SysConfigEntity> rows) {
        return new SysConfigMapper() {
            @Override public List<SysConfigEntity> selectAll() { return rows; }
            @Override public List<SysConfigEntity> selectByGroup(String configGroup) {
                List<SysConfigEntity> out = new ArrayList<>();
                for (SysConfigEntity e : rows) {
                    if (configGroup.equals(e.getConfigGroup())) {
                        out.add(e);
                    }
                }
                return out;
            }
            @Override public SysConfigEntity selectByKey(String configGroup, String configKey) { return null; }
            @Override public SysConfigEntity selectById(Long id) { return null; }
            @Override public int updateValue(Long id, String configValue) { return 0; }
            @Override public int insert(SysConfigEntity entity) { return 0; }
            @Override public int deleteById(Long id) { return 0; }
        };
    }

    private static SysConfigEntity row(String group, String key, String value) {
        SysConfigEntity e = new SysConfigEntity();
        e.setConfigGroup(group);
        e.setConfigKey(key);
        e.setConfigValue(value);
        return e;
    }

    private static SysConfigEntity notifyRow(String key, String value) {
        return row(DingTalkNotifyService.CONFIG_GROUP, key, value);
    }

    /** 标准四档紧急度：1 紧急 / 2 高 / 3 普通 / 4 低，与预置 SQL 一致 */
    private static List<SysConfigEntity> urgencyRows() {
        List<SysConfigEntity> rows = new ArrayList<>();
        String[][] defs = {{"urgent", "紧急", "30"}, {"high", "高", "120"},
                {"normal", "普通", "480"}, {"low", "低", "1440"}};
        for (int i = 0; i < defs.length; i++) {
            SysConfigEntity e = row("urgency", defs[i][0], defs[i][2]);
            e.setConfigLabel(defs[i][1]);
            e.setSortOrder(i + 1);
            rows.add(e);
        }
        return rows;
    }

    private static ServiceTicketEntity candidate(long id, int remindCount, LocalDateTime lastRemind) {
        ServiceTicketEntity e = new ServiceTicketEntity();
        e.setId(id);
        e.setTicketNo("GD" + id);
        e.setTitle("住院部三楼打印机卡纸");
        e.setUrgency(1);
        e.setLocation("住院部3楼护士站");
        e.setContactName("张三");
        e.setDueTime(LocalDateTime.now().minusMinutes(90));
        e.setRemindCount(remindCount);
        e.setLastRemindTime(lastRemind);
        return e;
    }

    /** 组装被测服务：mapper 全替身，参数走真实 SysConfigService + 手写替身 */
    private static final class Fixture {
        final ServiceTicketMapper ticketMapper = mock(ServiceTicketMapper.class);
        final ServiceTicketLogMapper logMapper = mock(ServiceTicketLogMapper.class);
        final TicketRemindNotifyService remindNotify = mock(TicketRemindNotifyService.class);
        final TicketService service;

        Fixture(List<SysConfigEntity> configRows) {
            SysConfigMapper cfgMapper = stubMapper(configRows);
            service = new TicketService(ticketMapper, logMapper,
                    mock(TicketChannelMapper.class), mock(TicketChannelService.class),
                    mock(TicketRateLimiter.class), mock(TicketFormTokenService.class),
                    mock(TicketNoGenerator.class), mock(WorkCategoryMapper.class),
                    mock(WorkRecordMapper.class), mock(UserMapper.class), mock(DeptMapper.class),
                    cfgMapper, new SysConfigService(cfgMapper), new ObjectMapper(),
                    mock(ApplicationEventPublisher.class), remindNotify);
        }
    }

    private static List<SysConfigEntity> defaultConfig() {
        List<SysConfigEntity> rows = urgencyRows();
        rows.add(notifyRow(TicketService.KEY_REMIND_ENABLED, "1"));
        return rows;
    }

    // ------------------------------------------------------------ 扫描主流程

    @Test
    @DisplayName("催办开关关闭：直接返回 0，连候选都不查")
    void disabledSkipsEverything() {
        List<SysConfigEntity> rows = defaultConfig();
        rows.add(notifyRow(TicketService.KEY_REMIND_ENABLED, "0"));
        Fixture f = new Fixture(rows);
        assertEquals(0, f.service.remindOverdueTickets());
        verifyNoInteractions(f.ticketMapper, f.remindNotify, f.logMapper);
    }

    @Test
    @DisplayName("紧急度名单全是脏值：宁可不催也不误催，返回 0 且不查库")
    void allInvalidUrgencyCodesSkip() {
        List<SysConfigEntity> rows = defaultConfig();
        rows.add(notifyRow(TicketService.KEY_REMIND_URGENCIES, "abc,xyz"));
        Fixture f = new Fixture(rows);
        assertEquals(0, f.service.remindOverdueTickets());
        verifyNoInteractions(f.ticketMapper, f.remindNotify);
    }

    @Test
    @DisplayName("CAS 抢占失败（刚被受理/另一实例抢先）：跳过，不推送也不写日志")
    void claimLostSkipsPushAndLog() {
        Fixture f = new Fixture(defaultConfig());
        ServiceTicketEntity e = candidate(7L, 1, LocalDateTime.now().minusMinutes(20));
        when(f.ticketMapper.selectRemindCandidates(anyList(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of(e));
        when(f.ticketMapper.claimRemind(eq(7L), eq(1), eq(e.getLastRemindTime()), any()))
                .thenReturn(0);

        assertEquals(0, f.service.remindOverdueTickets());
        verifyNoInteractions(f.remindNotify, f.logMapper);
    }

    @Test
    @DisplayName("抢占成功：按第 N+1 次推送，写 REMIND 日志留痕，返回实际催办条数")
    void claimWonPushesAndLogs() {
        Fixture f = new Fixture(defaultConfig());
        LocalDateTime last = LocalDateTime.now().minusMinutes(20);
        ServiceTicketEntity e = candidate(9L, 1, last);
        when(f.ticketMapper.selectRemindCandidates(anyList(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of(e));
        when(f.ticketMapper.claimRemind(eq(9L), eq(1), eq(last), any())).thenReturn(1);
        when(f.remindNotify.sendRemind(eq(9L), eq("GD9"), anyString(), any(), anyString(),
                anyString(), anyString(), any(), eq(2), eq(3))).thenReturn(true);

        assertEquals(1, f.service.remindOverdueTickets());
        verify(f.remindNotify).sendRemind(eq(9L), eq("GD9"), eq("住院部三楼打印机卡纸"), any(),
                eq("紧急"), eq("住院部3楼护士站"), eq("张三"), any(), eq(2), eq(3));

        ArgumentCaptor<ServiceTicketLogEntity> captor = ArgumentCaptor.forClass(ServiceTicketLogEntity.class);
        verify(f.logMapper).insert(captor.capture());
        ServiceTicketLogEntity logEntry = captor.getValue();
        assertEquals("REMIND", logEntry.getAction());
        assertEquals("系统", logEntry.getOperatorName());
        assertTrue(logEntry.getRemark().contains("第 2/3 次"));
        assertTrue(logEntry.getRemark().contains("已推送钉钉群"));
        assertEquals(0, logEntry.getVisibleToReporter());
    }

    @Test
    @DisplayName("钉钉未送达：日志如实标注，不当成已催办成功糊弄受理台")
    void pushFailureIsLoggedHonestly() {
        Fixture f = new Fixture(defaultConfig());
        ServiceTicketEntity e = candidate(11L, 0, null);
        when(f.ticketMapper.selectRemindCandidates(anyList(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of(e));
        when(f.ticketMapper.claimRemind(eq(11L), eq(0), eq(null), any())).thenReturn(1);
        when(f.remindNotify.sendRemind(anyLong(), anyString(), anyString(), any(), anyString(),
                anyString(), anyString(), any(), anyInt(), anyInt())).thenReturn(false);

        assertEquals(1, f.service.remindOverdueTickets());
        ArgumentCaptor<ServiceTicketLogEntity> captor = ArgumentCaptor.forClass(ServiceTicketLogEntity.class);
        verify(f.logMapper).insert(captor.capture());
        assertTrue(captor.getValue().getRemark().contains("钉钉未送达"));
    }

    @Test
    @DisplayName("间隔与次数上限越界时钳制到安全范围（5~1440 分钟 / 1~10 次）")
    void intervalAndMaxCountAreClamped() {
        List<SysConfigEntity> rows = defaultConfig();
        rows.add(notifyRow(TicketService.KEY_REMIND_INTERVAL_MINUTES, "1"));
        rows.add(notifyRow(TicketService.KEY_REMIND_MAX_COUNT, "99"));
        Fixture f = new Fixture(rows);
        when(f.ticketMapper.selectRemindCandidates(anyList(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of());

        f.service.remindOverdueTickets();
        verify(f.ticketMapper).selectRemindCandidates(eq(List.of(1, 2)), eq(5), eq(10), eq(10));
    }

    // ------------------------------------------------------------ 紧急度名单解析

    @Test
    @DisplayName("名单留空回落默认：取比「普通」更急的前两档（紧急+高）")
    void defaultUrgencyCodesAreTopTwo() {
        Fixture f = new Fixture(defaultConfig());
        assertEquals(List.of(1, 2), f.service.remindUrgencyCodes());
    }

    @Test
    @DisplayName("名单显式配置：认逗号/分号/空白，去重，脏值跳过不整体失效")
    void explicitUrgencyCodesParsedTolerantly() {
        List<SysConfigEntity> rows = defaultConfig();
        rows.add(notifyRow(TicketService.KEY_REMIND_URGENCIES, "1, abc；2 2"));
        Fixture f = new Fixture(rows);
        assertEquals(List.of(1, 2), f.service.remindUrgencyCodes());
    }

    @Test
    @DisplayName("紧急度配置整组缺失且名单留空：返回空名单，本轮不催")
    void noUrgencyConfigYieldsEmptyList() {
        List<SysConfigEntity> rows = new ArrayList<>();
        rows.add(notifyRow(TicketService.KEY_REMIND_ENABLED, "1"));
        Fixture f = new Fixture(rows);
        assertEquals(List.of(), f.service.remindUrgencyCodes());
    }

    // ------------------------------------------------------------ 催办消息组装

    private static TicketRemindNotifyService remindService(String atMobiles, String baseUrl,
                                                           SysConfigEntity... extra) {
        DingTalkNotifyService dingTalk = mock(DingTalkNotifyService.class);
        when(dingTalk.atMobilesValue()).thenReturn(atMobiles);
        when(dingTalk.effectiveBaseUrl()).thenReturn(baseUrl);
        List<SysConfigEntity> rows = new ArrayList<>(List.of(extra));
        return new TicketRemindNotifyService(new SysConfigService(stubMapper(rows)), dingTalk);
    }

    @Test
    @DisplayName("催办消息带单号/第N次/紧急程度/超时时长与处理链接，@手机号双写")
    @SuppressWarnings("unchecked")
    void remindMarkdownCarriesSummaryAndAt() {
        TicketRemindNotifyService s = remindService("13800000001", "https://ops.example.com");
        Map<String, Object> body = s.buildRemindMarkdown(1L, "GD0001", "打印机卡纸", "信息科",
                "紧急", "3楼护士站", "张三", LocalDateTime.now().minusMinutes(90), 2, 3, false);

        assertEquals("markdown", body.get("msgtype"));
        Map<String, Object> markdown = (Map<String, Object>) body.get("markdown");
        String text = (String) markdown.get("text");
        assertTrue(text.contains("GD0001"));
        assertTrue(text.contains("第 2/3 次催办"));
        assertTrue(text.contains("紧急"));
        assertTrue(text.contains("已超时"));
        assertTrue(text.contains("https://ops.example.com/m/handle/1"));
        assertTrue(text.contains("@13800000001"));
        assertFalse(text.contains("查询密码"));

        Map<String, Object> at = (Map<String, Object>) body.get("at");
        assertEquals(List.of("13800000001"), at.get("atMobiles"));
        assertEquals(false, at.get("isAtAll"));
        assertTrue(((String) markdown.get("title")).contains("第2次"));
    }

    @Test
    @DisplayName("催满且升级开关打开：最后一条 @所有人，请负责人协调")
    @SuppressWarnings("unchecked")
    void escalateAtAllOnLastAttempt() {
        TicketRemindNotifyService s = remindService("13800000001", "");
        Map<String, Object> body = s.buildRemindMarkdown(1L, "GD0001", "打印机卡纸", "信息科",
                "紧急", null, null, LocalDateTime.now().minusMinutes(200), 3, 3, true);
        Map<String, Object> at = (Map<String, Object>) body.get("at");
        assertEquals(true, at.get("isAtAll"));
        String text = (String) ((Map<String, Object>) body.get("markdown")).get("text");
        assertTrue(text.contains("请科室负责人协调处理"));
        assertFalse(text.contains("@13800000001"));
    }

    @Test
    @DisplayName("钉钉链路不可用：sendRemind 静默返回 false，不真正发送")
    void sendRemindSkipsWhenPushDisabled() {
        DingTalkNotifyService dingTalk = mock(DingTalkNotifyService.class);
        when(dingTalk.pushEnabled()).thenReturn(false);
        TicketRemindNotifyService s = new TicketRemindNotifyService(
                new SysConfigService(stubMapper(new ArrayList<>())), dingTalk);
        assertFalse(s.sendRemind(1L, "GD0001", "标题", null, "紧急", null, null,
                LocalDateTime.now().minusMinutes(60), 1, 3));
        verify(dingTalk, never()).sendQuietly(any(), anyString());
    }

    @Test
    @DisplayName("催满 + 升级开关开：sendRemind 发出的消息体带 isAtAll=true")
    @SuppressWarnings("unchecked")
    void sendRemindEscalatesWhenConfigured() {
        DingTalkNotifyService dingTalk = mock(DingTalkNotifyService.class);
        when(dingTalk.pushEnabled()).thenReturn(true);
        when(dingTalk.sendQuietly(any(), anyString())).thenReturn(true);
        List<SysConfigEntity> rows = new ArrayList<>();
        rows.add(notifyRow(TicketRemindNotifyService.KEY_REMIND_AT_ALL, "1"));
        TicketRemindNotifyService s = new TicketRemindNotifyService(
                new SysConfigService(stubMapper(rows)), dingTalk);

        assertTrue(s.sendRemind(1L, "GD0001", "标题", null, "紧急", null, null,
                LocalDateTime.now().minusMinutes(60), 3, 3));
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(dingTalk).sendQuietly(captor.capture(), eq("GD0001"));
        assertEquals(true, ((Map<String, Object>) captor.getValue().get("at")).get("isAtAll"));
    }

    // ------------------------------------------------------------ 时长文案边界

    @Test
    @DisplayName("超时分钟数：空值与未超时按 0，已超时按实际分钟")
    void overdueMinutesBoundaries() {
        assertEquals(0L, TicketRemindNotifyService.overdueMinutes(null));
        assertEquals(0L, TicketRemindNotifyService.overdueMinutes(LocalDateTime.now().plusMinutes(30)));
        assertEquals(90L, TicketRemindNotifyService.overdueMinutes(LocalDateTime.now().minusMinutes(90)));
    }

    @Test
    @DisplayName("时长文案：不足一小时按分钟，整点省略分钟，其余小时+分钟")
    void spanTextBoundaries() {
        assertEquals("0 分钟", TicketRemindNotifyService.spanText(0));
        assertEquals("59 分钟", TicketRemindNotifyService.spanText(59));
        assertEquals("1 小时", TicketRemindNotifyService.spanText(60));
        assertEquals("1 小时 30 分钟", TicketRemindNotifyService.spanText(90));
        assertEquals("25 小时", TicketRemindNotifyService.spanText(1500));
    }
}