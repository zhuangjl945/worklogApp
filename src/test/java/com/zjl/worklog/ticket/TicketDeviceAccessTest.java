package com.zjl.worklog.ticket;

import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.ticket.dto.PublicSubmitRequest;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import com.zjl.worklog.ticket.mapper.ServiceTicketMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TicketDeviceAccessTest {
    private final ServiceTicketMapper mapper = mock(ServiceTicketMapper.class);
    private final TicketDeviceAccess devices = new TicketDeviceAccess(mapper);
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final TicketService service = mock(TicketService.class);
    private final PublicTicketController controller = new PublicTicketController(
            null, null, null, service, devices, null, null, null);

    private Cookie submit() {
        request.setSecure(true);
        request.addHeader("X-Ticket-Auth", "device");
        when(service.submit(any(), any(), any())).thenReturn(TicketService.SubmitResult.real("ST100001", "test"));
        controller.submit(new PublicSubmitRequest(), request, response);
        Cookie cookie = response.getCookie("__Host-worklog-tickets");
        assertNotNull(cookie);
        assertTrue(cookie.isHttpOnly());
        assertTrue(cookie.getSecure());
        assertEquals("/", cookie.getPath());
        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Strict"));
        assertEquals(365 * 86400, cookie.getMaxAge());
        assertTrue(cookie.getValue().matches("[0-9a-f]{64}"));
        verify(mapper).bindDevice(TicketQueryCode.digest(cookie.getValue()), "ST100001", 365);
        return cookie;
    }

    @Test
    void reopenAndUseOnlyGrantedTicket() {
        Cookie cookie = submit();
        MockHttpServletRequest reopened = new MockHttpServletRequest();
        reopened.setSecure(true);
        reopened.setCookies(cookie);
        assertThrows(BizException.class, () -> devices.list(reopened));
        reopened.addHeader("X-Ticket-Auth", "device");
        String hash = TicketQueryCode.digest(cookie.getValue());
        ServiceTicketEntity ticket = new ServiceTicketEntity();
        when(mapper.selectDeviceTicket(hash, "ST100001")).thenReturn(ticket);
        assertSame(ticket, devices.require("ST100001", reopened));
        assertThrows(BizException.class, () -> devices.require("ST100002", reopened));
        devices.list(reopened);
        verify(mapper).listDeviceTickets(hash);
        devices.forget("ST100001", reopened);
        verify(mapper).forgetDeviceTicket(hash, "ST100001");
        verify(service, never()).requireVisitorAccess(any(), any(), any());
    }

    @Test
    void emptyOrMalformedCookieGrantsNothing() {
        request.addHeader("X-Ticket-Auth", "device");
        assertEquals(List.of(), devices.list(request));
        request.setCookies(new Cookie("worklog-tickets", "invalid"));
        assertThrows(BizException.class, () -> controller.detail("ST100001", "device", request));
        assertThrows(BizException.class, () -> controller.remember("ST100001", "device", request, response));
        verifyNoInteractions(mapper, service);
    }

    @Test
    void reuseValidGrantAndRotateUnknownCookie() {
        Cookie cookie = submit();
        request.setCookies(cookie);
        String hash = TicketQueryCode.digest(cookie.getValue());
        when(mapper.hasDeviceGrant(hash)).thenReturn(true, false);
        MockHttpServletResponse next = new MockHttpServletResponse();
        devices.bind("ST100002", request, next);
        verify(mapper).bindDevice(hash, "ST100002", 365);
        MockHttpServletResponse rotated = new MockHttpServletResponse();
        devices.bind("ST100003", request, rotated);
        assertNotEquals(cookie.getValue(), rotated.getCookie(cookie.getName()).getValue());
    }

    @Test
    void fakeSubmissionCannotBind() {
        request.addHeader("X-Ticket-Auth", "device");
        when(service.submit(any(), any(), any())).thenReturn(TicketService.SubmitResult.fake("ST100001", "test"));
        controller.submit(new PublicSubmitRequest(), request, response);
        assertNull(response.getHeader("Set-Cookie"));
        verifyNoInteractions(mapper);
    }

    @Test
    void legacyBindingRequiresSuccessfulVerification() {
        when(service.requireVisitorAccess(eq("ST100001"), any(), any())).thenThrow(new BizException(40301, "验证失败"));
        assertThrows(BizException.class, () -> controller.remember("ST100001", "wrong", request, response));
        verifyNoInteractions(mapper);
        ServiceTicketEntity ticket = new ServiceTicketEntity();
        ticket.setTicketNo("ST100002");
        when(service.requireVisitorAccess(eq("ST100002"), any(), any())).thenReturn(ticket);
        controller.remember("ST100002", "test", request, response);
        verify(mapper).bindDevice(anyString(), eq("ST100002"), eq(365));
        assertTrue(response.getCookie("worklog-tickets").isHttpOnly());
    }
}
