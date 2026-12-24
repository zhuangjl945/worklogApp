package com.zjl.worklog.ticket.dto;
import java.math.BigDecimal;
import lombok.Data;
@Data public class TicketSatisfactionSummary { private long totalTickets, ratedCount, unratedCount, rating1, rating2, rating3, rating4, rating5; private BigDecimal averageRating; }
