package com.zjl.worklog.ticket;

import java.time.LocalDateTime;

/**
 * 新工单落库成功后发布的事件（不可变快照，不携带工单实体，避免监听方误改或触发懒加载）。
 *
 * <p>刻意不带报修人电话、查询密码与提交 IP：通知的读者是受理人员，
 * 电话等联系方式在受理台详情里看得到，没必要随消息扩散到 IM 群聊天记录里。
 */
public record TicketCreatedEvent(Long ticketId,
                                 String ticketNo,
                                 String title,
                                 String bizDeptName,
                                 String urgencyName,
                                 String location,
                                 String contactName,
                                 LocalDateTime dueTime) {
}
