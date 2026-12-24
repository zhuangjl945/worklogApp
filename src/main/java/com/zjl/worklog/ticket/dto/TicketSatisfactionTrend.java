package com.zjl.worklog.ticket.dto;
import java.math.BigDecimal;
import lombok.Data;
@Data public class TicketSatisfactionTrend { private String month; private long totalTickets, ratedCount; private BigDecimal averageRating; }
