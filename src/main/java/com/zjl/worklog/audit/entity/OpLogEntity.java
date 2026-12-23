package com.zjl.worklog.audit.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 操作日志：谁在什么时候对哪个对象做了什么，结果如何。
 * 只记写操作（POST/PUT/DELETE），查询不落库，避免日志表比业务表还大。
 */
@Data
public class OpLogEntity {

    private Long id;
    /** 操作人 ID；登录态缺失时为空（理论上到不了这里，安全链已拦） */
    private Long userId;
    private String username;
    private String realName;
    /** 业务模块中文名，见 OpLogCatalog */
    private String module;
    /** 动作中文名，见 OpLogCatalog */
    private String action;
    private String httpMethod;
    private String uri;
    /** 目标对象 ID：取路径里最后一个纯数字段，便于按对象追操作 */
    private String targetId;
    /** 请求参数摘要：敏感字段已脱敏、超长已截断 */
    private String detail;
    private String ip;
    private String userAgent;
    /** 1 成功 / 0 失败（按响应体 code 判定，业务失败也记） */
    private Integer success;
    private String errorMsg;
    private Integer costMs;
    private LocalDateTime createTime;
}