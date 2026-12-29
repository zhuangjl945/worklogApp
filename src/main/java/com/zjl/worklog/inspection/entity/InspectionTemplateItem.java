package com.zjl.worklog.inspection.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class InspectionTemplateItem {
    private Long id;
    private Long groupId;
    private String subgroupName;
    private String itemName;
    private String checkPoints;
    private String valueUnit;
    private Integer sortOrder;
    private Integer enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
