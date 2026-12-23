package com.zjl.worklog.contract.mapper;

import com.zjl.worklog.contract.entity.ContractPaymentPlanEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface ContractPaymentPlanMapper {

    List<ContractPaymentPlanEntity> selectByContractId(@Param("contractId") Long contractId);

    ContractPaymentPlanEntity selectById(@Param("id") Long id);

    void insertBatch(@Param("plans") List<ContractPaymentPlanEntity> plans);

    int updateRecord(ContractPaymentPlanEntity entity);

    /**
     * 带状态守卫的登记更新（CAS）：
     * recorded=false 时仅当库里 status<>20（未登记）才更新，防并发重复登记；
     * recorded=true  时仅当库里 status=20（已登记）才更新，防改到未登记/状态已变的记录。
     * 返回受影响行数，0 表示守卫未命中。
     */
    int updateRecordGuarded(@Param("plan") ContractPaymentPlanEntity plan, @Param("recorded") boolean recorded);

    int updateStatus(@Param("id") Long id, @Param("status") Integer status);

    BigDecimal sumActualAmountByContractId(@Param("contractId") Long contractId);

    BigDecimal sumPlanAmountByContractId(@Param("contractId") Long contractId);

    int markOverdueBefore(@Param("date") LocalDate date);

    List<com.zjl.worklog.contract.entity.ContractPaymentPlanEntity> selectExpiring(@Param("days") int days, @Param("status") Integer status);

    List<com.zjl.worklog.contract.entity.ContractPaymentPlanEntity> selectExpiringWithDept(@Param("days") int days, @Param("status") Integer status, @Param("deptId") Long deptId);

    void insert(ContractPaymentPlanEntity entity);
}
