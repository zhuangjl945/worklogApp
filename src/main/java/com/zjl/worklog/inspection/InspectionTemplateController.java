package com.zjl.worklog.inspection;

import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.inspection.entity.InspectionTemplateGroup;
import com.zjl.worklog.inspection.entity.InspectionTemplateItem;
import com.zjl.worklog.inspection.mapper.InspectionTemplateMapper;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.Permission;
import com.zjl.worklog.security.PermissionService;
import com.zjl.worklog.security.UserContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 巡检模板维护。读对所有登录用户开放（填巡检单要拉模板），写收口到 inspection.manage。
 * 删除沿用工作分类的口径：只做停用（enabled=0），不做物理删除，历史单据靠快照不受影响。
 */
@Validated
@RestController
@RequestMapping("/api/inspection/templates")
public class InspectionTemplateController {

    private final InspectionTemplateMapper templateMapper;
    private final PermissionService permissions;

    public InspectionTemplateController(InspectionTemplateMapper templateMapper, PermissionService permissions) {
        this.templateMapper = templateMapper;
        this.permissions = permissions;
    }

    /** 分组 + 组内项的树。enabledOnly=true 给填写页用，false 给模板管理页用 */
    @GetMapping
    public ApiResponse<List<GroupWithItems>> tree(@RequestParam(defaultValue = "false") boolean enabledOnly) {
        requireLogin();
        return ApiResponse.ok(buildTree(enabledOnly));
    }

    List<GroupWithItems> buildTree(boolean enabledOnly) {
        List<InspectionTemplateGroup> groups = templateMapper.selectGroups();
        List<InspectionTemplateItem> items = templateMapper.selectItems(null, enabledOnly);
        List<GroupWithItems> tree = new ArrayList<>();
        for (InspectionTemplateGroup g : groups) {
            if (enabledOnly && (g.getEnabled() == null || g.getEnabled() != 1)) {
                continue;
            }
            GroupWithItems node = new GroupWithItems();
            node.setId(g.getId());
            node.setGroupName(g.getGroupName());
            node.setSortOrder(g.getSortOrder());
            node.setEnabled(g.getEnabled());
            node.setItems(items.stream().filter(i -> g.getId().equals(i.getGroupId())).toList());
            tree.add(node);
        }
        return tree;
    }

    @PostMapping("/groups")
    public ApiResponse<Map<String, Long>> createGroup(@Valid @RequestBody SaveGroupRequest req) {
        requireManage();
        InspectionTemplateGroup entity = new InspectionTemplateGroup();
        entity.setGroupName(req.getGroupName().trim());
        entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        entity.setEnabled(req.getEnabled() == null ? 1 : req.getEnabled());
        templateMapper.insertGroup(entity);
        return ApiResponse.ok(Collections.singletonMap("id", entity.getId()));
    }

    @PutMapping("/groups/{id}")
    public ApiResponse<Boolean> updateGroup(@PathVariable Long id, @Valid @RequestBody SaveGroupRequest req) {
        requireManage();
        requireGroup(id);
        InspectionTemplateGroup entity = new InspectionTemplateGroup();
        entity.setId(id);
        entity.setGroupName(req.getGroupName() == null ? null : req.getGroupName().trim());
        entity.setSortOrder(req.getSortOrder());
        entity.setEnabled(req.getEnabled());
        templateMapper.updateGroup(entity);
        return ApiResponse.ok(true);
    }

    @PostMapping("/items")
    public ApiResponse<Map<String, Long>> createItem(@Valid @RequestBody SaveItemRequest req) {
        requireManage();
        requireGroup(req.getGroupId());
        InspectionTemplateItem entity = new InspectionTemplateItem();
        entity.setGroupId(req.getGroupId());
        entity.setSubgroupName(normalizeSubgroup(req.getSubgroupName()));
        entity.setItemName(req.getItemName().trim());
        entity.setCheckPoints(req.getCheckPoints());
        entity.setValueUnit(req.getValueUnit());
        entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        entity.setEnabled(req.getEnabled() == null ? 1 : req.getEnabled());
        templateMapper.insertItem(entity);
        return ApiResponse.ok(Collections.singletonMap("id", entity.getId()));
    }

    @PutMapping("/items/{id}")
    public ApiResponse<Boolean> updateItem(@PathVariable Long id, @Valid @RequestBody SaveItemRequest req) {
        requireManage();
        if (templateMapper.selectItemById(id) == null) {
            throw new BizException(40001, "巡检项不存在");
        }
        if (req.getGroupId() != null) {
            requireGroup(req.getGroupId());
        }
        InspectionTemplateItem entity = new InspectionTemplateItem();
        entity.setId(id);
        entity.setGroupId(req.getGroupId());
        entity.setSubgroupName(req.getSubgroupName() == null ? null : normalizeSubgroup(req.getSubgroupName()));
        entity.setItemName(req.getItemName() == null ? null : req.getItemName().trim());
        entity.setCheckPoints(req.getCheckPoints());
        entity.setValueUnit(req.getValueUnit());
        entity.setSortOrder(req.getSortOrder());
        entity.setEnabled(req.getEnabled());
        templateMapper.updateItem(entity);
        return ApiResponse.ok(true);
    }

    private void requireGroup(Long groupId) {
        if (groupId == null || templateMapper.selectGroupById(groupId) == null) {
            throw new BizException(40001, "巡检分组不存在");
        }
    }

    private String normalizeSubgroup(String value) {
        return value == null || value.isBlank() ? "其他检查" : value.trim();
    }

    private CurrentUser requireLogin() {
        CurrentUser cu = UserContext.get();
        if (cu == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        return cu;
    }

    private void requireManage() {
        CurrentUser cu = requireLogin();
        if (!permissions.allows(cu, Permission.INSPECTION_MANAGE)) {
            throw new BizException(40003, "该功能需要「" + permissions.minRoleLabel(Permission.INSPECTION_MANAGE) + "」及以上角色");
        }
    }

    // --- DTOs ---
    @Data
    public static class GroupWithItems {
        private Long id;
        private String groupName;
        private Integer sortOrder;
        private Integer enabled;
        private List<InspectionTemplateItem> items;
    }

    @Data
    public static class SaveGroupRequest {
        @NotBlank
        @Size(max = 50)
        private String groupName;
        private Integer sortOrder;
        private Integer enabled;
    }

    @Data
    public static class SaveItemRequest {
        @NotNull
        private Long groupId;
        @Size(max = 50)
        private String subgroupName;
        @NotBlank
        @Size(max = 100)
        private String itemName;
        @Size(max = 500)
        private String checkPoints;
        @Size(max = 20)
        private String valueUnit;
        private Integer sortOrder;
        private Integer enabled;
    }
}
