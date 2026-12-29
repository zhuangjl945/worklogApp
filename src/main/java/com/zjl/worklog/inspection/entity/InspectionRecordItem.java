package com.zjl.worklog.inspection.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class InspectionRecordItem {
    private Long id;
    private Long recordId;
    private Long templateItemId;
    private String groupName;
    private String subgroupName;
    private Integer groupSort;
    private String itemName;
    private String checkPoints;
    private String valueUnit;
    private Integer itemSort;
    /** 0-未填，1-正常，2-异常，3-不适用 */
    private Integer result;
    private String valueText;
    private String abnormalDesc;
    /** 附件图片 objectKey 的 JSON 数组字符串（≤5 张，巡检目录） */
    private String imageUrls;
    private Long ticketId;
    /** 关联工单号（联查 service_ticket 带出，仅展示） */
    private String ticketNo;
    /** 关联工单状态（联查带出，仅展示；30/40 视为已处理） */
    private Integer ticketStatus;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
