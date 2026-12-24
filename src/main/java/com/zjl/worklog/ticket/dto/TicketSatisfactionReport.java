package com.zjl.worklog.ticket.dto;
import java.util.List;
import lombok.Data;
@Data public class TicketSatisfactionReport { private TicketSatisfactionSummary summary; private List<TicketSatisfactionTrend> trend; }
