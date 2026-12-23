package com.zjl.worklog.audit.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 登录日志：成功与失败都留痕。失败原因直接存业务提示文案，
 * 排查「谁在撞库」「谁总被锁」时不用再翻应用日志。
 */
@Data
public class LoginLogEntity {

    private Long id;
    /** 登录成功或账号存在时才有值；账号不存在的尝试为空 */
    private Long userId;
    private String username;
    private String realName;
    private String ip;
    private String userAgent;
    /** 1 成功 / 0 失败 */
    private Integer success;
    /** 失败原因：验证码错误 / 用户名或密码错误 / 失败次数过多等 */
    private String failReason;
    private LocalDateTime createTime;
}