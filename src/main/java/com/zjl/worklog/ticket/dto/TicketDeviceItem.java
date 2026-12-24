package com.zjl.worklog.ticket.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.zjl.worklog.ticket.TicketStatus;
import lombok.Data;

import java.time.LocalDateTime;

/** 本机列表只返回摘要，不返回联系方式、内部备注或访问凭证。 */
@Data
public class TicketDeviceItem {
    private String ticketNo;
    private String title;
    private Integer status;
    private String progress;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updated;

    public String getStatusName() {
        return TicketStatus.labelOf(status);
    }
}
