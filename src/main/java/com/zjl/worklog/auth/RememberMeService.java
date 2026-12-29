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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 保持登录（Remember-Me）：登录成功后向浏览器下发长效 HttpOnly Cookie，
 * 短效 JWT 过期后凭 Cookie 静默换新，钉钉推送链接隔几天点开也不用重新登录。
 *
 * <p>与工单设备授权 {@code TicketDeviceAccess} 同一套安全做法：
 * <ul>
 *   <li>凭证是 32 字节 SecureRandom，库里只存 SHA-256 摘要（user_login_grant），拖库拿不到可用凭证；</li>
 *   <li>Cookie HttpOnly + SameSite=Strict，HTTPS 下加 Secure 并用 __Host- 前缀；</li>
 *   <li>有效期取参数配置 system|remember_me_days（默认 30 天，钳制 1~90），每次续期滑动延长；</li>
 *   <li>退出登录删当前凭证，改密/禁用/调角色按用户整批删除——长效凭证不能绕过强制下线。</li>
 * </ul>
 *
 * <p>续期签发的新 JWT 用库里当前角色，管理员改过角色后最迟一次续期就生效，
 * 不必等当事人手动重新登录（管理动作本身也会直接删掉全部凭证，双保险）。
 */
@Service
public class RememberMeService {

    private static final Logger log = LoggerFactory.getLogger(RememberMeService.class);

    static final int DEFAULT_DAYS = 30;
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 90;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final LoginGrantMapper grantMapper;
    private final UserMapper userMapper;
    private final JwtTokenService tokenService;
    private final SysConfigService sysConfig;

    public RememberMeService(LoginGrantMapper grantMapper,
                             UserMapper userMapper,
                             JwtTokenService tokenService,
                             SysConfigService sysConfig) {
        this.grantMapper = grantMapper;
        this.userMapper = userMapper;
        this.tokenService = tokenService;
        this.sysConfig = sysConfig;
    }

    /** 生效中的保持登录天数：参数页可调，钳制在 1~90，改坏也不会变成永久通行证 */
    int effectiveDays() {
        int wanted = sysConfig.getInt(SysConfigService.GROUP_SYSTEM,
                SysConfigService.KEY_REMEMBER_ME_DAYS, DEFAULT_DAYS);
        return Math.max(MIN_DAYS, Math.min(MAX_DAYS, wanted));
    }

    private boolean secure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }

    private String cookieName(HttpServletRequest request) {
        return secure(request) ? "__Host-worklog-session" : "worklog-session";
    }

    /** 只认 64 位小写 hex，脏 Cookie 一律当没有 */
    private String token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (cookieName(request).equals(cookie.getName()) && cookie.getValue() != null
                    && cookie.getValue().matches("[0-9a-f]{64}")) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private void writeCookie(HttpServletRequest request, HttpServletResponse response, String value, int days) {
        boolean secure = secure(request);
        ResponseCookie cookie = ResponseCookie.from(cookieName(request), value)
                .httpOnly(true).secure(secure).sameSite("Strict")
                .path("/").maxAge(Duration.ofDays(days)).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /**
     * 登录成功后签发。每次都换新凭证：共用浏览器换账号登录时，
     * 旧凭证必须先作废，绝不能让新账号沿用上一个用户的授权行。
     */
    public void issue(Long userId, HttpServletRequest request, HttpServletResponse response) {
        String old = token(request);
        if (old != null) {
            grantMapper.deleteByHash(TicketTokens.sha256Hex(old));
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String value = HexFormat.of().formatHex(bytes);
        int days = effectiveDays();
        grantMapper.insert(TicketTokens.sha256Hex(value), userId, days);
        writeCookie(request, response, value, days);
    }

    /**
     * 凭 Cookie 换新 JWT（公开接口 /api/auth/refresh）。
     * 凭证有效且账号仍启用才放行；顺手滑动续期，常用设备一直不用重新登录。
     */
    public LoginResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        String value = token(request);
        Long userId = value == null ? null : grantMapper.selectUserIdByHash(TicketTokens.sha256Hex(value));
        if (userId == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        UserEntity user = userMapper.selectById(userId);
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            // 账号已删/已禁用：凭证一并作废，别让死账号的 Cookie 留在库里
            grantMapper.deleteByUserId(userId);
            throw new BizException(401, "未登录或登录已过期");
        }
        Role role = Role.of(user.getRole());
        String token = tokenService.generateToken(user.getId(), user.getUsername(),
                user.getDeptId(), user.getRealName(), role);

        int days = effectiveDays();
        grantMapper.renew(TicketTokens.sha256Hex(value), days);
        writeCookie(request, response, value, days);

        LoginResponse.UserView userView = new LoginResponse.UserView(
                user.getId(), user.getUsername(), user.getRealName(), user.getDeptId(), user.getStatus(),
                role.name(), role.getLabel(), false);
        return new LoginResponse("Bearer", token, tokenService.effectiveExpireSeconds(), userView);
    }

    /** 退出登录：作废当前浏览器凭证并清 Cookie。凭证不存在也照样清，登出必须幂等 */
    public void clear(HttpServletRequest request, HttpServletResponse response) {
        String value = token(request);
        if (value != null) {
            grantMapper.deleteByHash(TicketTokens.sha256Hex(value));
        }
        writeCookie(request, response, "", 0);
    }

    /** 改密 / 禁用 / 调角色等管理动作：该用户所有设备的保持登录全部作废 */
    public void revokeUser(Long userId) {
        if (userId != null) {
            grantMapper.deleteByUserId(userId);
        }
    }

    /** 每天凌晨清理过期凭证行；与审计清理同一套「异常吞掉等下一轮」约定 */
    @Scheduled(cron = "0 50 3 * * ?")
    public void purgeExpired() {
        try {
            int n = grantMapper.deleteExpired();
            if (n > 0) {
                log.info("清理过期保持登录凭证 {} 条", n);
            }
        } catch (Exception e) {
            log.warn("清理过期保持登录凭证失败：{}", e.getMessage());
        }
    }
}