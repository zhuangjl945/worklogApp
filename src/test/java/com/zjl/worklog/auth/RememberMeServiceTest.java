package com.zjl.worklog.auth;

import com.zjl.worklog.auth.dto.LoginResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.config.SysConfigService;
import com.zjl.worklog.security.JwtTokenService;
import com.zjl.worklog.security.Role;
import com.zjl.worklog.ticket.TicketTokens;
import com.zjl.worklog.user.entity.UserEntity;
import com.zjl.worklog.user.mapper.LoginGrantMapper;
import com.zjl.worklog.user.mapper.UserMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 保持登录：Cookie 只存随机凭证、库里只存摘要，续期/退出/吊销的边界都要钉住 */
class RememberMeServiceTest {

    private final LoginGrantMapper grantMapper = mock(LoginGrantMapper.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final JwtTokenService tokenService = mock(JwtTokenService.class);
    private final SysConfigService sysConfig = mock(SysConfigService.class);
    private final RememberMeService service =
            new RememberMeService(grantMapper, userMapper, tokenService, sysConfig);

    private static UserEntity user(int status) {
        UserEntity user = new UserEntity();
        user.setId(7L);
        user.setUsername("admin");
        user.setRealName("管理员");
        user.setDeptId(1L);
        user.setStatus(status);
        user.setRole("ADMIN");
        return user;
    }

    @Test
    @DisplayName("签发：HTTPS 下 __Host- 前缀 + HttpOnly + Secure + Strict，库里只落摘要")
    void issueWritesSecureCookieAndDigestOnly() {
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(30);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSecure(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.issue(7L, request, response);

        Cookie cookie = response.getCookie("__Host-worklog-session");
        assertNotNull(cookie);
        assertTrue(cookie.isHttpOnly());
        assertTrue(cookie.getSecure());
        assertEquals("/", cookie.getPath());
        assertEquals(30 * 86400, cookie.getMaxAge());
        assertTrue(cookie.getValue().matches("[0-9a-f]{64}"));
        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Strict"));
        verify(grantMapper).insert(TicketTokens.sha256Hex(cookie.getValue()), 7L, 30);
    }

    @Test
    @DisplayName("签发：换账号登录时先作废浏览器里的旧凭证，绝不沿用上一个用户的授权")
    void issueRevokesPreviousCookie() {
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(30);
        MockHttpServletRequest request = new MockHttpServletRequest();
        String old = "a".repeat(64);
        request.setCookies(new Cookie("worklog-session", old));
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.issue(8L, request, response);

        verify(grantMapper).deleteByHash(TicketTokens.sha256Hex(old));
        Cookie cookie = response.getCookie("worklog-session");
        assertNotNull(cookie);
        assertNotEquals(old, cookie.getValue());
    }

    @Test
    @DisplayName("续期：凭证有效且账号启用才换新 token，并滑动续期")
    void refreshIssuesNewTokenAndRenews() {
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(30);
        String value = "b".repeat(64);
        String hash = TicketTokens.sha256Hex(value);
        when(grantMapper.selectUserIdByHash(hash)).thenReturn(7L);
        when(userMapper.selectById(7L)).thenReturn(user(1));
        when(tokenService.generateToken(eq(7L), eq("admin"), eq(1L), eq("管理员"), eq(Role.ADMIN)))
                .thenReturn("fresh-token");
        when(tokenService.effectiveExpireSeconds()).thenReturn(3600L);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("worklog-session", value));
        MockHttpServletResponse response = new MockHttpServletResponse();

        LoginResponse resp = service.refresh(request, response);
        assertEquals("fresh-token", resp.getToken());
        assertEquals(3600L, resp.getExpireIn());
        assertEquals("ADMIN", resp.getUser().getRole());
        verify(grantMapper).renew(hash, 30);
        assertEquals(value, response.getCookie("worklog-session").getValue());
    }

    @Test
    @DisplayName("续期：没有凭证或凭证过期一律 401，不查用户不签 token")
    void refreshWithoutValidGrantIs401() {
        MockHttpServletRequest empty = new MockHttpServletRequest();
        assertEquals(401, assertThrows(BizException.class,
                () -> service.refresh(empty, new MockHttpServletResponse())).getCode());

        MockHttpServletRequest malformed = new MockHttpServletRequest();
        malformed.setCookies(new Cookie("worklog-session", "not-a-valid-token"));
        assertEquals(401, assertThrows(BizException.class,
                () -> service.refresh(malformed, new MockHttpServletResponse())).getCode());
        verifyNoInteractions(userMapper, tokenService);

        MockHttpServletRequest expired = new MockHttpServletRequest();
        String value = "c".repeat(64);
        expired.setCookies(new Cookie("worklog-session", value));
        when(grantMapper.selectUserIdByHash(TicketTokens.sha256Hex(value))).thenReturn(null);
        assertEquals(401, assertThrows(BizException.class,
                () -> service.refresh(expired, new MockHttpServletResponse())).getCode());
        verifyNoInteractions(userMapper, tokenService);
    }

    @Test
    @DisplayName("续期：账号被禁用时拒绝并把该用户凭证全部作废")
    void refreshDisabledAccountRevokesGrants() {
        String value = "d".repeat(64);
        when(grantMapper.selectUserIdByHash(TicketTokens.sha256Hex(value))).thenReturn(7L);
        when(userMapper.selectById(7L)).thenReturn(user(0));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("worklog-session", value));
        assertEquals(401, assertThrows(BizException.class,
                () -> service.refresh(request, new MockHttpServletResponse())).getCode());
        verify(grantMapper).deleteByUserId(7L);
        verify(tokenService, never()).generateToken(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("退出：删当前凭证并下发 maxAge=0 的清除 Cookie；没有凭证也照样清")
    void clearDeletesGrantAndExpiresCookie() {
        String value = "e".repeat(64);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("worklog-session", value));
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.clear(request, response);
        verify(grantMapper).deleteByHash(TicketTokens.sha256Hex(value));
        assertEquals(0, response.getCookie("worklog-session").getMaxAge());

        MockHttpServletResponse bare = new MockHttpServletResponse();
        service.clear(new MockHttpServletRequest(), bare);
        assertEquals(0, bare.getCookie("worklog-session").getMaxAge());
        // 没有凭证时不应再多删一次：整个用例里 deleteByHash 只该被上面那次调用
        verify(grantMapper, times(1)).deleteByHash(anyString());
    }

    @Test
    @DisplayName("天数钳制：参数页写 0 或 999 都收敛到 1~90，读不到按 30")
    void daysAreClamped() {
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(0);
        assertEquals(1, service.effectiveDays());
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(999);
        assertEquals(90, service.effectiveDays());
        when(sysConfig.getInt(eq("system"), eq("remember_me_days"), anyInt())).thenReturn(30);
        assertEquals(30, service.effectiveDays());
    }

    @Test
    @DisplayName("账号级吊销：删该用户全部凭证，null 用户不触发")
    void revokeUserDeletesAllGrants() {
        service.revokeUser(7L);
        verify(grantMapper).deleteByUserId(7L);
        service.revokeUser(null);
        verify(grantMapper, never()).deleteByUserId(null);
    }
}