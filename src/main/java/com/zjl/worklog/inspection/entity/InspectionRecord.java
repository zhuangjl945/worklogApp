package com.zjl.worklog.inspection.entity;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class InspectionRecord {
    private Long id;
    private LocalDate inspectDate;
    private Long userId;
    private String userName;
    /** 1-草稿，2-已提交 */
    private Integer status;
    private Integer abnormalCount;
    private String remark;
    private Long reviewerId;
    private String reviewerName;
    private LocalDateTime reviewTime;
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}