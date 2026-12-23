package com.zjl.worklog.contract;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.api.PageParams;
import com.zjl.worklog.common.api.PageResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.contract.entity.ContractMainEntity;
import com.zjl.worklog.contract.entity.ContractPaymentPlanEntity;
import com.zjl.worklog.contract.mapper.ContractMainMapper;
import com.zjl.worklog.contract.mapper.ContractPaymentPlanMapper;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.Role;
import com.zjl.worklog.security.UserContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Validated
@RestController
@RequestMapping("/api")
public class ContractController {

    private final ContractMainMapper contractMainMapper;
    private final ContractPaymentPlanMapper contractPaymentPlanMapper;
    private final ObjectMapper objectMapper;

    public ContractController(ContractMainMapper contractMainMapper,
                              ContractPaymentPlanMapper contractPaymentPlanMapper,
                              ObjectMapper objectMapper) {
        this.contractMainMapper = contractMainMapper;
        this.contractPaymentPlanMapper = contractPaymentPlanMapper;
        this.objectMapper = objectMapper;
    }

    // --- 合同接口 ---

    @PostMapping("/contract")
    public ApiResponse<Map<String, Long>> create(@Valid @RequestBody CreateContractRequest req) {
        checkContractNoUnique(req.getContractNo(), null);
        CurrentUser cu = getCurrentUser();

        // 后端二次校验：合同科室强制归属当前用户科室，不信任前端传入
        if (cu.getDeptId() == null) {
            throw new BizException(40300, "当前用户未分配科室，无法创建合同");
        }

        ContractMainEntity entity = new ContractMainEntity();
        copyProperties(req, entity);
        entity.setDeptId(cu.getDeptId());
        entity.setStatus(10); // 草稿
        entity.setCreatedBy(cu.getId());
        entity.setUpdatedBy(cu.getId());

        contractMainMapper.insert(entity);
        return ApiResponse.ok(Collections.singletonMap("id", entity.getId()));
    }

    @PutMapping("/contract/{id}")
    public ApiResponse<Boolean> update(@PathVariable Long id, @Valid @RequestBody UpdateContractRequest req) {
        ContractMainEntity existed = getAndCheckContract(id);
        if (existed.getStatus() != 10) {
            throw new BizException(40001, "仅草稿状态合同可编辑");
        }
        checkContractNoUnique(req.getContractNo(), id);
        CurrentUser cu = getCurrentUser();

        applyDraftFields(existed, req);
        existed.setUpdatedBy(cu.getId());

        contractMainMapper.update(existed);
        return ApiResponse.ok(true);
    }

    @PutMapping("/contract/{id}/attachments")
    public ApiResponse<Boolean> updateAttachments(@PathVariable Long id, @Valid @RequestBody UpdateAttachmentsRequest req) {
        ContractMainEntity existed = getAndCheckContract(id);
        if (existed.getStatus() != 30) {
            throw new BizException(40001, "仅执行中合同可调整附件");
        }
        CurrentUser cu = getCurrentUser();

        existed.setContractFileUrl(req.getContractFileUrl());
        existed.setUpdatedBy(cu.getId());

        contractMainMapper.update(existed);
        return ApiResponse.ok(true);
    }

    @GetMapping("/contract/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable Long id) {
        ContractMainEntity contract = getAndCheckContract(id);
        List<ContractPaymentPlanEntity> plans = contractPaymentPlanMapper.selectByContractId(id);
        
        Map<String, Object> res = new HashMap<>();
        res.put("contract", contract);
        res.put("paymentPlans", plans);

        // 如果是续签合同，补充来源合同编号
        if (contract.getRenewFromId() != null) {
            ContractMainEntity fromContract = contractMainMapper.selectById(contract.getRenewFromId());
            if (fromContract != null) {
                res.put("renewFromNo", fromContract.getContractNo());
            }
        }
        return ApiResponse.ok(res);
    }

    @GetMapping("/contract/list")
    public ApiResponse<PageResponse<ContractMainEntity>> list(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String contractNo,
            @RequestParam(required = false) String contractName,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer contractDirection,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) Long managerId,
            @RequestParam(required = false) Long deptId
    ) {
        page = PageParams.page(page);
        size = PageParams.size(size);

        // 后端二次校验：非管理员强制使用当前用户的科室ID；
        // 未分配科室的非管理员一律拒绝（fail-closed），不允许借 deptId 参数看任意科室甚至全量
        CurrentUser cu = getCurrentUser();
        Long effectiveDeptId;
        if (cu.getRole() == Role.ADMIN) {
            effectiveDeptId = deptId; // 管理员可按科室筛选，不传则看全量
        } else {
            if (cu.getDeptId() == null) {
                throw new BizException(40300, "当前用户未分配科室，无法查看合同");
            }
            effectiveDeptId = cu.getDeptId();
        }

        long total = contractMainMapper.count(contractNo, contractName, status, contractDirection, supplierId, managerId, effectiveDeptId);
        long offset = PageParams.offset(page, size);

        List<ContractMainEntity> records = total == 0 ? List.of() : 
            contractMainMapper.selectPage(offset, size, contractNo, contractName, status, contractDirection, supplierId, managerId, effectiveDeptId);
        
        return ApiResponse.ok(PageResponse.of(page, size, total, records));
    }

    @DeleteMapping("/contract/{id}")
    public ApiResponse<Boolean> delete(@PathVariable Long id) {
        ContractMainEntity existed = getAndCheckContract(id);
        if (existed.getStatus() != 10) {
            throw new BizException(40001, "仅草稿状态合同可删除");
        }
        contractMainMapper.markDeleted(id, getCurrentUser().getId());
        return ApiResponse.ok(true);
    }

    @Transactional
    @PostMapping("/contract/{id}/start")
    public ApiResponse<Boolean> start(@PathVariable Long id) {
        ContractMainEntity contract = getAndCheckContract(id);
        if (contract.getStatus() != 10) {
            throw new BizException(40001, "合同状态非草稿，无法启动");
        }

        // 更新合同状态
        contractMainMapper.updateStatus(id, 30, getCurrentUser().getId());

        // 解析 paymentSchedule 生成付款计划
        List<ContractPaymentPlanEntity> plans = new ArrayList<>();
        if (contract.getPaymentSchedule() != null && !contract.getPaymentSchedule().isBlank()) {
            try {
                List<PaymentPlanItem> items = objectMapper.readValue(contract.getPaymentSchedule(), new TypeReference<>() {});
                if (!items.isEmpty()) {
                    for (PaymentPlanItem item : items) {
                        ContractPaymentPlanEntity p = new ContractPaymentPlanEntity();
                        p.setContractId(id);
                        p.setPlanNo(item.getPlanNo());
                        p.setPlanType(contract.getContractDirection()); // 合同方向即款项类型
                        p.setPlanAmount(item.getPlanAmount());
                        p.setPlanDate(item.getPlanDate());
                        p.setStatus(10); // 待处理
                        plans.add(p);
                    }
                }
            } catch (Exception e) {
                throw new BizException(50000, "合同付款计划解析失败");
            }
        }
        
        // 一次性付款（paymentTerms=1）且无付款计划时，自动生成一条
        if (plans.isEmpty() && contract.getPaymentTerms() != null && contract.getPaymentTerms() == 1) {
            ContractPaymentPlanEntity p = new ContractPaymentPlanEntity();
            p.setContractId(id);
            p.setPlanNo("01");
            p.setPlanType(contract.getContractDirection());
            p.setPlanAmount(contract.getContractAmount());
            p.setPlanDate(contract.getEndDate()); // 默认以合同结束日期为计划付款日
            p.setStatus(10); // 待处理
            plans.add(p);
        }
        
        if (!plans.isEmpty()) {
            contractPaymentPlanMapper.insertBatch(plans);
        }

        return ApiResponse.ok(true);
    }

    @PostMapping("/contract/{id}/complete")
    public ApiResponse<Boolean> complete(@PathVariable Long id) {
        getAndCheckContract(id);
        contractMainMapper.updateStatus(id, 40, getCurrentUser().getId());
        return ApiResponse.ok(true);
    }

    @PostMapping("/contract/{id}/terminate")
    public ApiResponse<Boolean> terminate(@PathVariable Long id) {
        getAndCheckContract(id);
        contractMainMapper.updateStatus(id, 50, getCurrentUser().getId());
        return ApiResponse.ok(true);
    }

    /**
     * 合同续签：基于原合同复制生成一份新合同（草稿），合同编号自动加后缀。
     * 规则：复制全部字段后可编辑；任何状态都允许续签入口。
     */
    @Transactional
    @PostMapping("/contract/{id}/renew")
    public ApiResponse<Map<String, Long>> renew(@PathVariable Long id) {
        ContractMainEntity origin = getAndCheckContract(id);
        CurrentUser cu = getCurrentUser();

        String newContractNo = generateRenewContractNo(origin);
        checkContractNoUnique(newContractNo, null);

        ContractMainEntity renewed = new ContractMainEntity();
        // 复制全部业务字段
        renewed.setContractNo(newContractNo);
        renewed.setContractName(origin.getContractName());
        renewed.setContractType(origin.getContractType());
        renewed.setContractDirection(origin.getContractDirection());
        renewed.setCustomerId(origin.getCustomerId());
        renewed.setCustomerName(origin.getCustomerName());
        renewed.setSupplierId(origin.getSupplierId());
        renewed.setSupplierName(origin.getSupplierName());
        renewed.setContractAmount(origin.getContractAmount());
        renewed.setStartDate(origin.getStartDate());
        renewed.setEndDate(origin.getEndDate());
        renewed.setIsLongTerm(Boolean.TRUE.equals(origin.getIsLongTerm()));
        renewed.setSignDate(origin.getSignDate());
        renewed.setPaymentTerms(origin.getPaymentTerms());
        renewed.setPaymentSchedule(origin.getPaymentSchedule());
        renewed.setContractFileUrl(origin.getContractFileUrl());
        renewed.setDeptId(origin.getDeptId());
        renewed.setManagerId(origin.getManagerId());

        // 续签信息
        renewed.setRenewFromId(origin.getId());
        int originCount = origin.getRenewCount() == null ? 0 : origin.getRenewCount();
        renewed.setRenewCount(originCount + 1);

        // 新合同状态与审计字段
        renewed.setStatus(10); // 草稿
        renewed.setCreatedBy(cu.getId());
        renewed.setUpdatedBy(cu.getId());

        contractMainMapper.insert(renewed);

        // 可选：更新来源合同续签次数（便于列表展示）
        origin.setRenewCount(originCount + 1);
        origin.setUpdatedBy(cu.getId());
        contractMainMapper.update(origin);

        return ApiResponse.ok(Collections.singletonMap("id", renewed.getId()));
    }

    @GetMapping("/contract/expiring")
    public ApiResponse<List<ContractMainEntity>> expiring(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "30") Integer status) {
        // 后端二次校验：强制使用当前用户的科室ID；
        // 非管理员未分配科室时直接返回空，避免 deptId=null 被 mapper 解释成“全量”
        CurrentUser cu = getCurrentUser();
        if (cu.getRole() != Role.ADMIN && cu.getDeptId() == null) {
            return ApiResponse.ok(List.of());
        }
        days = Math.max(1, Math.min(days, 365));
        return ApiResponse.ok(contractMainMapper.selectExpiringWithDept(days, status, cu.getDeptId()));
    }

    @GetMapping("/payment-plan/expiring")
    public ApiResponse<List<ContractPaymentPlanEntity>> expiringPayments(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "10") Integer status) {
        // 后端二次校验：强制使用当前用户的科室ID；非管理员未分配科室时直接返回空
        CurrentUser cu = getCurrentUser();
        if (cu.getRole() != Role.ADMIN && cu.getDeptId() == null) {
            return ApiResponse.ok(List.of());
        }
        days = Math.max(1, Math.min(days, 365));
        return ApiResponse.ok(contractPaymentPlanMapper.selectExpiringWithDept(days, status, cu.getDeptId()));
    }

    // --- 付款接口 ---

    @GetMapping("/contract/{id}/payment-plans")
    public ApiResponse<List<ContractPaymentPlanEntity>> getPaymentPlans(@PathVariable Long id) {
        // 付款计划含金额/凭证号等敏感信息，必须先过合同归属校验（安全审计 H-3）
        getAndCheckContract(id);
        return ApiResponse.ok(contractPaymentPlanMapper.selectByContractId(id));
    }

    @Transactional
    @PostMapping("/payment-plan/{id}/record")
    public ApiResponse<Boolean> recordPayment(@PathVariable Long id, @Valid @RequestBody RecordPaymentRequest req) {
        ContractPaymentPlanEntity plan = contractPaymentPlanMapper.selectById(id);
        if (plan == null) throw new BizException(40001, "付款计划不存在");
        // Integer 与 int 直接比较会在 status=null 时拆箱 NPE，用常量 equals 做 null 安全比较
        if (Integer.valueOf(20).equals(plan.getStatus())) throw new BizException(40001, "该款项已登记，请勿重复操作");

        // 后端二次校验：校验付款计划对应合同的科室权限
        ContractMainEntity contract = getAndCheckContract(plan.getContractId());
        // 锁住合同行，把同一合同的并发登记串行化，避免两笔并发都通过金额校验后合计超额
        contractMainMapper.selectByIdForUpdate(contract.getId());

        // 校验累计金额
        BigDecimal currentSum = contractPaymentPlanMapper.sumActualAmountByContractId(plan.getContractId());
        if (currentSum.add(req.getActualAmount()).compareTo(contract.getContractAmount()) > 0) {
            throw new BizException(40001, "累计付款金额超过合同总金额");
        }

        plan.setActualDate(req.getActualDate());
        plan.setActualAmount(req.getActualAmount());
        plan.setVoucherNo(req.getVoucherNo());
        plan.setPayMethod(req.getPayMethod());
        plan.setRemark(req.getRemark());
        plan.setRecordedBy(getCurrentUser().getId());
        plan.setRecordedTime(LocalDateTime.now());
        plan.setStatus(20); // 已付款/已收款

        // 带状态守卫更新：仅当库里仍未登记时才生效，并发重复登记在此兜底
        if (contractPaymentPlanMapper.updateRecordGuarded(plan, false) == 0) {
            throw new BizException(40001, "该款项已登记，请勿重复操作");
        }
        return ApiResponse.ok(true);
    }

    @Transactional
    @PutMapping("/payment-plan/{id}")
    public ApiResponse<Boolean> updatePaymentRecord(@PathVariable Long id, @Valid @RequestBody RecordPaymentRequest req) {
        ContractPaymentPlanEntity plan = contractPaymentPlanMapper.selectById(id);
        if (plan == null) throw new BizException(40001, "付款计划不存在");
        // 修改入口只针对“已登记”的记录；未登记的走登记接口，避免绕过状态机写入实付金额（安全审计 L-4）
        if (!Integer.valueOf(20).equals(plan.getStatus())) {
            throw new BizException(40001, "该款项尚未登记，请先登记付款");
        }

        // 后端二次校验：校验付款计划对应合同的科室权限
        ContractMainEntity contract = getAndCheckContract(plan.getContractId());
        // 锁住合同行，串行化同一合同的金额校验
        contractMainMapper.selectByIdForUpdate(contract.getId());

        // 重校验累计金额：先剔除本笔旧金额，再加上新金额，防止改大金额后合计超过合同总额
        BigDecimal oldActual = plan.getActualAmount() == null ? BigDecimal.ZERO : plan.getActualAmount();
        BigDecimal currentSum = contractPaymentPlanMapper.sumActualAmountByContractId(plan.getContractId());
        if (currentSum.subtract(oldActual).add(req.getActualAmount()).compareTo(contract.getContractAmount()) > 0) {
            throw new BizException(40001, "累计付款金额超过合同总金额");
        }

        plan.setActualDate(req.getActualDate());
        plan.setActualAmount(req.getActualAmount());
        plan.setVoucherNo(req.getVoucherNo());
        plan.setPayMethod(req.getPayMethod());
        plan.setRemark(req.getRemark());
        plan.setRecordedBy(getCurrentUser().getId());
        plan.setRecordedTime(LocalDateTime.now());

        // 带状态守卫更新：仅当库里仍是已登记状态时才生效
        if (contractPaymentPlanMapper.updateRecordGuarded(plan, true) == 0) {
            throw new BizException(40001, "该款项状态已变化，请刷新后重试");
        }
        return ApiResponse.ok(true);
    }

    @Transactional
    @PostMapping("/contract/{contractId}/payment-plan")
    public ApiResponse<Long> addPaymentPlan(@PathVariable Long contractId, @Valid @RequestBody AddPaymentPlanRequest req) {
        ContractMainEntity contract = getAndCheckContract(contractId);
        // 允许执行中(30)或已过期(60)的合同添加付款计划
        if (contract.getStatus() != 30 && contract.getStatus() != 60) {
            throw new BizException(40001, "仅执行中或已过期合同可添加付款计划");
        }

        // 锁住合同行，串行化同一合同的计划金额校验
        contractMainMapper.selectByIdForUpdate(contract.getId());
        // 校验计划金额合计不能大于合同总金额
        BigDecimal currentPlanSum = contractPaymentPlanMapper.sumPlanAmountByContractId(contractId);
        if (currentPlanSum.add(req.getPlanAmount()).compareTo(contract.getContractAmount()) > 0) {
            throw new BizException(40001, String.format("付款计划合计金额(%.2f)不能大于合同总金额(%.2f)",
                    currentPlanSum.add(req.getPlanAmount()), contract.getContractAmount()));
        }

        ContractPaymentPlanEntity plan = new ContractPaymentPlanEntity();
        plan.setContractId(contractId);
        plan.setPlanNo(req.getPlanNo());
        plan.setPlanType(contract.getContractDirection());
        plan.setPlanAmount(req.getPlanAmount());
        plan.setPlanDate(req.getPlanDate());
        plan.setStatus(10); // 待处理
        plan.setCreatedTime(LocalDateTime.now());

        contractPaymentPlanMapper.insert(plan);
        return ApiResponse.ok(plan.getId());
    }

    // --- 私有辅助方法 ---

    private CurrentUser getCurrentUser() {
        CurrentUser cu = UserContext.get();
        if (cu == null) throw new BizException(40100, "未登录");
        return cu;
    }

    private ContractMainEntity getAndCheckContract(Long id) {
        ContractMainEntity entity = contractMainMapper.selectById(id);
        if (entity == null) throw new BizException(40001, "合同不存在");

        CurrentUser cu = getCurrentUser();
        // fail-closed：除管理员外，双方科室都必须存在且一致才放行。
        // 旧逻辑在任一方科室为 null 时直接放行，等于把无科室账号变成跨科室万能钥匙（安全审计 H-2）
        if (cu.getRole() != Role.ADMIN) {
            if (cu.getDeptId() == null || entity.getDeptId() == null || !cu.getDeptId().equals(entity.getDeptId())) {
                throw new BizException(40300, "无权操作该合同");
            }
        }

        return entity;
    }

    private void checkContractNoUnique(String contractNo, Long excludeId) {
        ContractMainEntity existed = contractMainMapper.selectByContractNo(contractNo);
        if (existed != null && !existed.getId().equals(excludeId)) {
            throw new BizException(40001, "合同编号 " + contractNo + " 已存在");
        }
    }

    private String generateRenewContractNo(ContractMainEntity origin) {
        String baseNo = origin.getContractNo();
        // 尝试匹配已有后缀如 -01, -02 等，如果匹配成功则移除它，取前面的作为 baseNo
        if (baseNo.matches(".*-\\d{2}$")) {
            baseNo = baseNo.substring(0, baseNo.length() - 3);
        }
        
        int next = (origin.getRenewCount() == null ? 0 : origin.getRenewCount()) + 1;
        String newNo;
        while (true) {
            newNo = String.format("%s-%02d", baseNo, next);
            // 查询数据库确认该编号是否已存在
            if (contractMainMapper.selectByContractNo(newNo) == null) {
                break;
            }
            next++; // 如果已存在，序号继续往后递增
        }
        return newNo;
    }

    /**
     * 草稿可编辑字段。科室以更新前的值为准，请求体里的 deptId 一律丢掉。
     */
    void applyDraftFields(ContractMainEntity existed, BaseContractRequest req) {
        Long ownerDeptId = existed.getDeptId();
        copyProperties(req, existed);
        existed.setDeptId(ownerDeptId);
    }

    private void copyProperties(BaseContractRequest src, ContractMainEntity dest) {
        dest.setContractNo(src.getContractNo());
        dest.setContractName(src.getContractName());
        dest.setContractType(src.getContractType());
        dest.setContractDirection(src.getContractDirection());
        dest.setCustomerId(src.getCustomerId());
        dest.setCustomerName(src.getCustomerName());
        dest.setSupplierId(src.getSupplierId());
        dest.setSupplierName(src.getSupplierName());
        dest.setContractAmount(src.getContractAmount());
        ContractPeriod period = ContractPeriod.of(src.getStartDate(), src.getEndDate(), src.getIsLongTerm());
        dest.setStartDate(period.startDate());
        dest.setEndDate(period.endDate());
        dest.setIsLongTerm(period.isLongTerm());
        dest.setSignDate(src.getSignDate());
        dest.setPaymentTerms(src.getPaymentTerms());
        dest.setContractFileUrl(src.getContractFileUrl());
        // 科室不从请求体拷贝。创建接口在拷贝后强制写成当前用户科室；
        // 草稿更新走 applyDraftFields，保留库里的原科室。
        dest.setManagerId(src.getManagerId());
        try {
            dest.setPaymentSchedule(objectMapper.writeValueAsString(src.getPaymentSchedule()));
        } catch (Exception e) {
            dest.setPaymentSchedule("[]");
        }
    }

    // --- DTO ---

    @Data
    public static class UpdateAttachmentsRequest {
        private String contractFileUrl;
    }

    @Data
    public static class BaseContractRequest {
        @NotBlank(message = "合同编号不能为空")
        private String contractNo;
        @NotBlank(message = "合同名称不能为空")
        private String contractName;
        @NotNull
        private Integer contractType;
        @NotNull
        private Integer contractDirection;
        private Long customerId;
        private String customerName;
        private Long supplierId;
        private String supplierName;
        @NotNull
        private BigDecimal contractAmount;
        @NotNull
        private LocalDate startDate;
        private LocalDate endDate;
        private Boolean isLongTerm;
        private LocalDate signDate;
        private Integer paymentTerms;
        private List<PaymentPlanItem> paymentSchedule;
        private String contractFileUrl;
        private Long deptId;
        private Long managerId;

        public String getContractFileUrl() {
            return contractFileUrl;
        }

        public void setContractFileUrl(String contractFileUrl) {
            this.contractFileUrl = contractFileUrl;
        }
    }

    public static class CreateContractRequest extends BaseContractRequest {}
    public static class UpdateContractRequest extends BaseContractRequest {}

    @Data
    public static class PaymentPlanItem {
        private String planNo;
        private BigDecimal planAmount;
        private LocalDate planDate;
    }

    @Data
    public static class RecordPaymentRequest {
        @NotNull
        private LocalDate actualDate;
        @NotNull
        private BigDecimal actualAmount;
        private String voucherNo;
        private String payMethod;
        private String remark;
    }

    @Data
    public static class AddPaymentPlanRequest {
        @NotBlank(message = "阶段名称不能为空")
        private String planNo;
        @NotNull(message = "计划金额不能为空")
        private BigDecimal planAmount;
        @NotNull(message = "计划日期不能为空")
        private LocalDate planDate;
    }
}
