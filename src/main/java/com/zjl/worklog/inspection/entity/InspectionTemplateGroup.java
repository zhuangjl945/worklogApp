package com.zjl.worklog.inspection.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class InspectionTemplateGroup {
    private Long id;
    private String groupName;
    private Integer sortOrder;
    private Integer enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}