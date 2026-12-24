package com.zjl.worklog.ticket;

import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.ticket.dto.TicketDeviceItem;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import com.zjl.worklog.ticket.mapper.ServiceTicketMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** 浏览器凭证仅通过 HttpOnly Cookie 传输。显式请求头区分设备授权与旧版逐单密码。 */
@Service
public class TicketDeviceAccess {
    static final String MODE = "device";
    private static final int DAYS = 365;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ServiceTicketMapper mapper;

    public TicketDeviceAccess(ServiceTicketMapper mapper) {
        this.mapper = mapper;
    }

    private boolean secure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }

    private String cookieName(HttpServletRequest request) {
        return secure(request) ? "__Host-worklog-tickets" : "worklog-tickets";
    }

    private String token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (cookieName(request).equals(cookie.getName()) && cookie.getValue() != null
                    && cookie.getValue().matches("[0-9a-f]{64}")) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** 仅在新单实际落库或旧单已通过原密码验证后调用，不能由客户端指定新凭证。 */
    public void bind(String ticketNo, HttpServletRequest request, HttpServletResponse response) {
        String value = token(request);
        if (value == null || !mapper.hasDeviceGrant(TicketQueryCode.digest(value))) {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            value = HexFormat.of().formatHex(bytes);
        }
        mapper.bindDevice(TicketQueryCode.digest(value), ticketNo, DAYS);
        boolean secure = secure(request);
        ResponseCookie cookie = ResponseCookie.from(cookieName(request), value)
                .httpOnly(true).secure(secure).sameSite("Strict")
                .path(secure ? "/" : "/api/public/tickets").maxAge(Duration.ofDays(DAYS)).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String deviceHash(HttpServletRequest request) {
        if (!MODE.equals(request.getHeader("X-Ticket-Auth"))) {
            throw new BizException(40301, "请从我的工单进入");
        }
        String value = token(request);
        return value == null ? null : TicketQueryCode.digest(value);
    }

    public List<TicketDeviceItem> list(HttpServletRequest request) {
        String hash = deviceHash(request);
        return hash == null ? List.of() : mapper.listDeviceTickets(hash);
    }

    public ServiceTicketEntity require(String ticketNo, HttpServletRequest request) {
        String hash = deviceHash(request);
        ServiceTicketEntity ticket = hash == null ? null :
                mapper.selectDeviceTicket(hash, ticketNo.trim().toUpperCase(Locale.ROOT));
        if (ticket == null) {
            throw new BizException(40301, "本浏览器没有该工单的有效授权，请返回我的工单");
        }
        return ticket;
    }

    public void forget(String ticketNo, HttpServletRequest request) {
        String hash = deviceHash(request);
        if (hash != null) mapper.forgetDeviceTicket(hash, ticketNo);
    }
}
