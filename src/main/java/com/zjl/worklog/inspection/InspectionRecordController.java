package com.zjl.worklog.inspection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.api.PageParams;
import com.zjl.worklog.common.api.PageResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.config.SysConfigService;
import com.zjl.worklog.inspection.entity.InspectionRecord;
import com.zjl.worklog.inspection.entity.InspectionRecordItem;
import com.zjl.worklog.inspection.entity.InspectionTemplateGroup;
import com.zjl.worklog.inspection.entity.InspectionTemplateItem;
import com.zjl.worklog.inspection.mapper.InspectionRecordMapper;
import com.zjl.worklog.inspection.mapper.InspectionTemplateMapper;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.Permission;
import com.zjl.worklog.security.PermissionService;
import com.zjl.worklog.security.UserContext;
import com.zjl.worklog.ticket.TicketService;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 日常巡检单。共享值班台账语义：全员可填、全员可查；
 * 每人每日一张（代码层控制），草稿可反复保存，提交后内容锁定；
 * 复核收口到 inspection.review；默认不允许复核本人提交的单，
 * 可由「参数配置 → 日常巡检 → 允许复核本人巡检单」开关放开（单人值班场景）。
 */
@Validated
@RestController
@RequestMapping("/api/inspection/records")
public class InspectionRecordController {

    /** 导出/批量打印一次最多带出的单据数，防止拉全表 */
    private static final long EXPORT_MAX_RECORDS = 500;

    private final InspectionRecordMapper recordMapper;
    private final InspectionTemplateMapper templateMapper;
    private final InspectionTemplateController templateController;
    private final PermissionService permissions;
    private final TicketService ticketService;
    private final ObjectMapper objectMapper;
    private final SysConfigService sysConfig;

    public InspectionRecordController(InspectionRecordMapper recordMapper,
                                      InspectionTemplateMapper templateMapper,
                                      InspectionTemplateController templateController,
                                      PermissionService permissions,
                                      TicketService ticketService,
                                      ObjectMapper objectMapper,
                                      SysConfigService sysConfig) {
        this.recordMapper = recordMapper;
        this.templateMapper = templateMapper;
        this.templateController = templateController;
        this.permissions = permissions;
        this.ticketService = ticketService;
        this.objectMapper = objectMapper;
        this.sysConfig = sysConfig;
    }

    /** 今日巡检页初始化：本人今日单据（可能为 null）+ 启用模板树 */
    @GetMapping("/today")
    public ApiResponse<TodayView> today() {
        CurrentUser cu = requireLogin();
        TodayView view = new TodayView();
        InspectionRecord record = recordMapper.selectByDateAndUser(LocalDate.now(), cu.getId());
        if (record != null) {
            RecordDetail detail = new RecordDetail();
            detail.setRecord(record);
            detail.setItems(recordMapper.selectItemsByRecordId(record.getId()));
            view.setRecord(detail);
        }
        view.setGroups(templateController.buildTree(true));
        return ApiResponse.ok(view);
    }

    /** 暂存（status=1）或提交（status=2）。当日已有草稿则覆盖更新，已提交则拒绝 */
    @PostMapping
    @Transactional
    public ApiResponse<Map<String, Long>> save(@Valid @RequestBody SaveRecordRequest req) {
        CurrentUser cu = requireLogin();
        int status = req.getStatus() == null ? 1 : req.getStatus();
        if (status != 1 && status != 2) {
            throw new BizException(40001, "状态不合法");
        }
        LocalDate today = LocalDate.now();
        InspectionRecord existed = recordMapper.selectByDateAndUser(today, cu.getId());
        if (existed != null && existed.getStatus() != null && existed.getStatus() == 2) {
            throw new BizException(40001, "今日巡检已提交，不能重复填写");
        }

        List<InspectionTemplateItem> enabledItems = templateMapper.selectItems(null, true);
        if (enabledItems.isEmpty()) {
            throw new BizException(40001, "暂无启用的巡检模板，请联系管理员维护");
        }
        Map<Long, InspectionTemplateItem> tplMap = enabledItems.stream()
                .collect(Collectors.toMap(InspectionTemplateItem::getId, Function.identity()));
        Map<Long, InspectionTemplateGroup> groupMap = templateMapper.selectGroups().stream()
                .collect(Collectors.toMap(InspectionTemplateGroup::getId, Function.identity()));

        // 请求项去重校验 + 必须都是当前启用的模板项（防止提交已停用项或伪造项）
        Map<Long, SaveItem> reqMap = new LinkedHashMap<>();
        for (SaveItem si : req.getItems()) {
            if (reqMap.put(si.getTemplateItemId(), si) != null) {
                throw new BizException(40001, "巡检项重复提交");
            }
            if (!tplMap.containsKey(si.getTemplateItemId())) {
                throw new BizException(40001, "包含已停用或不存在的巡检项，请刷新页面后重试");
            }
            int result = si.getResult() == null ? 0 : si.getResult();
            if (result < 0 || result > 3) {
                throw new BizException(40001, "巡检结果不合法");
            }
        }
        if (status == 2) {
            for (InspectionTemplateItem tpl : enabledItems) {
                SaveItem si = reqMap.get(tpl.getId());
                if (si == null || si.getResult() == null || si.getResult() == 0) {
                    throw new BizException(40001, "「" + tpl.getItemName() + "」尚未填写结果");
                }
                if (si.getResult() == 2 && (si.getAbnormalDesc() == null || si.getAbnormalDesc().isBlank())) {
                    throw new BizException(40001, "「" + tpl.getItemName() + "」为异常，必须填写异常说明");
                }
            }
        }

        // 快照模板字段：模板后续改名/停用不影响历史单据
        List<InspectionRecordItem> items = new ArrayList<>();
        int abnormalCount = 0;
        for (InspectionTemplateItem tpl : enabledItems) {
            SaveItem si = reqMap.get(tpl.getId());
            InspectionTemplateGroup group = groupMap.get(tpl.getGroupId());
            InspectionRecordItem item = new InspectionRecordItem();
            item.setTemplateItemId(tpl.getId());
            item.setGroupName(group == null ? "" : group.getGroupName());
            item.setSubgroupName(tpl.getSubgroupName() == null ? "其他检查" : tpl.getSubgroupName());
            item.setGroupSort(group == null || group.getSortOrder() == null ? 0 : group.getSortOrder());
            item.setItemName(tpl.getItemName());
            item.setCheckPoints(tpl.getCheckPoints());
            item.setValueUnit(tpl.getValueUnit());
            item.setItemSort(tpl.getSortOrder() == null ? 0 : tpl.getSortOrder());
            item.setResult(si == null || si.getResult() == null ? 0 : si.getResult());
            item.setValueText(si == null ? null : trimToNull(si.getValueText()));
            item.setAbnormalDesc(si == null ? null : trimToNull(si.getAbnormalDesc()));
            item.setImageUrls(writeImageKeys(si == null ? null : si.getImageKeys()));
            if (item.getResult() == 2) {
                abnormalCount++;
            }
            items.add(item);
        }

        Long recordId;
        if (existed == null) {
            InspectionRecord record = new InspectionRecord();
            record.setInspectDate(today);
            record.setUserId(cu.getId());
            record.setUserName(cu.getRealName() != null ? cu.getRealName() : cu.getUsername());
            record.setStatus(status);
            record.setAbnormalCount(abnormalCount);
            record.setRemark(trimToNull(req.getRemark()));
            recordMapper.insert(record);
            recordId = record.getId();
        } else {
            recordId = existed.getId();
            // WHERE status=1 兜底并发：两人同时操作时后提交的一方会在这里失败，而不是覆盖已提交单
            if (recordMapper.updateDraft(recordId, status, abnormalCount, trimToNull(req.getRemark())) == 0) {
                throw new BizException(40001, "巡检单状态已变化，请刷新页面");
            }
            recordMapper.deleteItemsByRecordId(recordId);
        }
        for (InspectionRecordItem item : items) {
            item.setRecordId(recordId);
        }
        recordMapper.insertItems(items);
        return ApiResponse.ok(Collections.singletonMap("id", recordId));
    }

    @GetMapping
    public ApiResponse<PageResponse<InspectionRecord>> page(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate dateTo,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Boolean abnormalOnly,
            @RequestParam(required = false, defaultValue = "false") boolean mine
    ) {
        CurrentUser cu = requireLogin();
        page = PageParams.page(page);
        size = PageParams.size(size);
        Long userId = mine ? cu.getId() : null;
        long total = recordMapper.count(dateFrom, dateTo, status, userId, abnormalOnly);
        List<InspectionRecord> records = total == 0
                ? List.of()
                : recordMapper.selectPage((page - 1) * size, size, dateFrom, dateTo, status, userId, abnormalOnly);
        return ApiResponse.ok(PageResponse.of(page, size, total, records));
    }

    @GetMapping("/{id}")
    public ApiResponse<RecordDetail> detail(@PathVariable Long id) {
        requireLogin();
        return ApiResponse.ok(requireDetail(id));
    }

    /** 复核确认：仅已提交且未复核的单；本人单默认拒绝，参数开关开启后放行 */
    @PostMapping("/{id}/review")
    public ApiResponse<Boolean> review(@PathVariable Long id) {
        CurrentUser cu = requireLogin();
        if (!permissions.allows(cu, Permission.INSPECTION_REVIEW)) {
            throw new BizException(40003, "该功能需要「" + permissions.minRoleLabel(Permission.INSPECTION_REVIEW) + "」及以上角色");
        }
        InspectionRecord record = recordMapper.selectById(id);
        if (record == null || record.getStatus() == null || record.getStatus() != 2) {
            throw new BizException(40001, "巡检单不存在或尚未提交");
        }
        // 单人值班时没人能替自己复核，留了开关；默认关闭，保持「不能复核本人单」的原约束
        if (!sysConfig.inspectionAllowSelfReview() && record.getUserId().equals(cu.getId())) {
            throw new BizException(40003, "不能复核本人提交的巡检单");
        }
        if (recordMapper.review(id, cu.getId(), cu.getRealName() != null ? cu.getRealName() : cu.getUsername()) == 0) {
            throw new BizException(40001, "巡检单已被复核，请刷新页面");
        }
        return ApiResponse.ok(true);
    }

    /**
     * 异常项转问题受理工单（P2 闭环）。仅已提交单的异常项、且未转过工单的可转；
     * 工单落到操作人所属科室的受理台，附件一并带入。回填用 CAS 防并发重复转单，
     * 失败整体回滚（含已插入的工单），不会出现「有工单但巡检项没关联」。
     */
    @PostMapping("/{id}/items/{itemId}/ticket")
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<Map<String, Object>> toTicket(@PathVariable Long id,
                                                     @PathVariable Long itemId,
                                                     @RequestBody(required = false) ToTicketRequest req) {
        CurrentUser cu = requireLogin();
        InspectionRecord record = recordMapper.selectById(id);
        if (record == null || record.getStatus() == null || record.getStatus() != 2) {
            throw new BizException(40001, "巡检单不存在或尚未提交，不能转工单");
        }
        InspectionRecordItem item = recordMapper.selectItemById(itemId);
        if (item == null || !id.equals(item.getRecordId())) {
            throw new BizException(40001, "巡检项不存在");
        }
        if (item.getResult() == null || item.getResult() != 2) {
            throw new BizException(40001, "仅异常项可转工单");
        }
        if (item.getTicketId() != null) {
            throw new BizException(40001, "该异常项已转过工单"
                    + (item.getTicketNo() == null ? "" : "（" + item.getTicketNo() + "）") + "，请勿重复提交");
        }

        String title = "[巡检异常] " + item.getItemName() + "（" + record.getInspectDate() + "）";
        StringBuilder content = new StringBuilder();
        content.append("来源：日常巡检 ").append(record.getInspectDate())
                .append("，巡检人：").append(record.getUserName()).append('\n');
        content.append("分组：").append(item.getGroupName()).append('\n');
        if (trimToNull(item.getCheckPoints()) != null) {
            content.append("巡检要点：").append(item.getCheckPoints()).append('\n');
        }
        if (trimToNull(item.getValueText()) != null) {
            content.append("实测值：").append(item.getValueText());
            if (trimToNull(item.getValueUnit()) != null) {
                content.append(' ').append(item.getValueUnit());
            }
            content.append('\n');
        }
        content.append("异常说明：").append(item.getAbnormalDesc() == null ? "（未填写）" : item.getAbnormalDesc());

        ServiceTicketEntity ticket = ticketService.createInternal(
                title, content.toString(), null,
                req == null ? null : req.getUrgency(),
                readImageKeys(item.getImageUrls()), cu);
        if (recordMapper.bindTicket(itemId, id, ticket.getId()) == 0) {
            throw new BizException(40001, "该异常项已转过工单，请刷新页面");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticketId", ticket.getId());
        out.put("ticketNo", ticket.getTicketNo());
        return ApiResponse.ok(out);
    }

    /** 删除仅限本人草稿；已提交的单是台账，不允许删 */
    @DeleteMapping("/{id}")
    public ApiResponse<Boolean> delete(@PathVariable Long id) {
        CurrentUser cu = requireLogin();
        if (recordMapper.softDeleteDraft(id, cu.getId()) == 0) {
            throw new BizException(40001, "仅可删除本人的草稿巡检单");
        }
        return ApiResponse.ok(true);
    }

    /**
     * 导出/批量打印数据源：按筛选条件或勾选 ID 拉单据 + 明细（上限 {@value EXPORT_MAX_RECORDS} 单）。
     * Excel 由前端 SheetJS 生成，打印版式由前端 inspectionPrint.js 生成，后端只出数据。
     */
    @GetMapping("/export")
    public ApiResponse<List<RecordDetail>> export(
            @RequestParam(required = false) List<Long> ids,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate dateTo,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Boolean abnormalOnly,
            @RequestParam(required = false, defaultValue = "false") boolean mine
    ) {
        CurrentUser cu = requireLogin();
        List<InspectionRecord> records;
        if (ids != null && !ids.isEmpty()) {
            if (ids.size() > EXPORT_MAX_RECORDS) {
                throw new BizException(40001, "一次最多导出 " + EXPORT_MAX_RECORDS + " 张巡检单");
            }
            records = new ArrayList<>();
            for (Long id : ids) {
                InspectionRecord r = recordMapper.selectById(id);
                if (r != null) {
                    records.add(r);
                }
            }
        } else {
            Long userId = mine ? cu.getId() : null;
            records = recordMapper.selectPage(0, EXPORT_MAX_RECORDS, dateFrom, dateTo, status, userId, abnormalOnly);
        }
        if (records.isEmpty()) {
            return ApiResponse.ok(List.of());
        }
        Map<Long, List<InspectionRecordItem>> itemMap = recordMapper
                .selectItemsByRecordIds(records.stream().map(InspectionRecord::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(InspectionRecordItem::getRecordId, HashMap::new, Collectors.toList()));
        List<RecordDetail> out = new ArrayList<>();
        for (InspectionRecord r : records) {
            RecordDetail d = new RecordDetail();
            d.setRecord(r);
            d.setItems(itemMap.getOrDefault(r.getId(), List.of()));
            out.add(d);
        }
        return ApiResponse.ok(out);
    }

    private RecordDetail requireDetail(Long id) {
        InspectionRecord record = recordMapper.selectById(id);
        if (record == null) {
            throw new BizException(40001, "巡检单不存在");
        }
        RecordDetail detail = new RecordDetail();
        detail.setRecord(record);
        detail.setItems(recordMapper.selectItemsByRecordId(id));
        return detail;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** 附件校验（目录前缀/去重/≤5 张收口在 TicketService）后序列化为 JSON 数组字符串 */
    private String writeImageKeys(List<String> keys) {
        List<String> normalized = ticketService.normalizeInspectionKeys(keys);
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception e) {
            throw new BizException(500, "附件信息保存失败");
        }
    }

    private List<String> readImageKeys(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(raw, objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            return List.of();
        }
    }

    private CurrentUser requireLogin() {
        CurrentUser cu = UserContext.get();
        if (cu == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        return cu;
    }

    // --- DTOs ---
    @Data
    public static class TodayView {
        private RecordDetail record;
        private List<InspectionTemplateController.GroupWithItems> groups;
    }

    @Data
    public static class RecordDetail {
        private InspectionRecord record;
        private List<InspectionRecordItem> items;
    }

    @Data
    public static class SaveRecordRequest {
        private Integer status;
        @Size(max = 500)
        private String remark;
        @NotNull
        private List<@Valid SaveItem> items;
    }

    @Data
    public static class SaveItem {
        @NotNull
        private Long templateItemId;
        private Integer result;
        @Size(max = 100)
        private String valueText;
        @Size(max = 500)
        private String abnormalDesc;
        /** 附件图片地址或 objectKey（≤5 张，服务端校验巡检目录前缀） */
        @Size(max = 5)
        private List<String> imageKeys;
    }

    @Data
    public static class ToTicketRequest {
        /** 紧急度 code（沿用问题受理的参数配置），不传取默认档 */
        private Integer urgency;
    }
}
