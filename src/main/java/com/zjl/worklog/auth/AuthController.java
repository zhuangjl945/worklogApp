package com.zjl.worklog.auth;

import com.zjl.worklog.audit.AuditService;
import com.zjl.worklog.auth.dto.CaptchaResponse;
import com.zjl.worklog.auth.dto.ChangePasswordRequest;
import com.zjl.worklog.auth.dto.LoginRequest;
import com.zjl.worklog.auth.dto.LoginResponse;
import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.JwtTokenService;
import com.zjl.worklog.security.PasswordService;
import com.zjl.worklog.security.Role;
import com.zjl.worklog.security.TokenRevocationService;
import com.zjl.worklog.security.UserContext;
import com.zjl.worklog.user.entity.UserEntity;
import com.zjl.worklog.user.mapper.UserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserMapper userMapper;
    private final PasswordService passwordService;
    private final JwtTokenService tokenService;
    private final LoginGuard loginGuard;
    private final LoginCaptchaService captchaService;
    private final AuditService auditService;
    private final TokenRevocationService tokenRevocationService;
    private final RememberMeService rememberMeService;

    public AuthController(UserMapper userMapper,
                          PasswordService passwordService,
                          JwtTokenService tokenService,
                          LoginGuard loginGuard,
                          LoginCaptchaService captchaService,
                          AuditService auditService,
                          TokenRevocationService tokenRevocationService,
                          RememberMeService rememberMeService) {
        this.userMapper = userMapper;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.loginGuard = loginGuard;
        this.captchaService = captchaService;
        this.auditService = auditService;
        this.tokenRevocationService = tokenRevocationService;
        this.rememberMeService = rememberMeService;
    }
    @GetMapping("/captcha")
    public ApiResponse<CaptchaResponse> captcha() {
        LoginCaptchaService.Issued issued = captchaService.issue();
        return ApiResponse.ok(new CaptchaResponse(issued.id(), issued.image()));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest req,
                                            HttpServletRequest request,
                                            HttpServletResponse response) {
        String ip = clientIp(request);
        String ua = request.getHeader("User-Agent");
        // 登录成败都要留痕：失败原因直接存业务提示，排查撞库/锁定不用再翻应用日志
        UserEntity user = null;
        try {
            loginGuard.checkAttempt(req.getUsername(), ip);
            captchaService.verifyAndConsume(req.getCaptchaId(), req.getCaptchaCode());

            user = userMapper.selectByUsername(req.getUsername());
            if (user == null) {
                loginGuard.onFailure(req.getUsername(), ip);
                throw new BizException(4001, "用户名或密码错误");
            }
            if (user.getStatus() != null && user.getStatus() == 0) {
                loginGuard.onFailure(req.getUsername(), ip);
                throw new BizException(4002, "账号已被禁用");
            }
            if (!passwordService.matchesAndUpgrade(user, req.getPassword())) {
                loginGuard.onFailure(req.getUsername(), ip);
                throw new BizException(4001, "用户名或密码错误");
            }
            loginGuard.onSuccess(req.getUsername(), ip);
            auditService.recordLogin(user.getId(), user.getUsername(), user.getRealName(), ip, ua, true, null);

            Role role = Role.of(user.getRole());
            String token = tokenService.generateToken(user.getId(), user.getUsername(), user.getDeptId(), user.getRealName(), role);

            // 刚签发的 token，生效角色必然等于库里角色，roleStale 恒为 false
            LoginResponse.UserView userView = new LoginResponse.UserView(
                    user.getId(), user.getUsername(), user.getRealName(), user.getDeptId(), user.getStatus(),
                    role.name(), role.getLabel(), false
            );

            // 保持登录（默认开启）：下发长效 HttpOnly Cookie，token 过期后前端凭它静默续期。
            // 显式传 false（共用电脑勾选取消）则不发；旧 Cookie 若存在也顺手清掉，避免换账号沿用。
            if (req.getRememberMe() == null || req.getRememberMe()) {
                rememberMeService.issue(user.getId(), request, response);
            } else {
                rememberMeService.clear(request, response);
            }

            // expireIn 必须回传实际签进 token 的那个值：参数页把有效期调短之后，
            // 还按 yml 报给前端就会出现「前端以为还有 8 小时，第 3 小时就 401」。
            return ApiResponse.ok(new LoginResponse("Bearer", token, tokenService.effectiveExpireSeconds(), userView));
        } catch (BizException e) {
            // 验证码错误、锁定、账号不存在、口令错误都记；user 已查到就带上 ID 和姓名
            auditService.recordLogin(user == null ? null : user.getId(), req.getUsername(),
                    user == null ? null : user.getRealName(), ip, ua, false, e.getMsg());
            throw e;
        }
    }
    /**
     * 保持登录续期（公开）：短效 JWT 过期后，前端凭长效 Cookie 静默换新 token。
     * 凭证无效 / 账号被禁用一律 401，前端此时才跳登录页。
     */
    @PostMapping("/refresh")
    public ApiResponse<LoginResponse> refresh(HttpServletRequest request, HttpServletResponse response) {
        return ApiResponse.ok(rememberMeService.refresh(request, response));
    }

    @GetMapping("/me")
    public ApiResponse<LoginResponse.UserView> me() {
        CurrentUser cu = UserContext.get();
        if (cu == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        UserEntity user = userMapper.selectById(cu.getId());
        if (user == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BizException(4002, "账号已被禁用");
        }
        // 生效角色取 token 里的，不取库里的：菜单收口必须和接口收口用同一个值，
        // 否则会出现「界面给了入口、点进去 403」这种比少给入口更糟的体验。
        Role effective = cu.getRole();
        return ApiResponse.ok(new LoginResponse.UserView(
                user.getId(), user.getUsername(), user.getRealName(), user.getDeptId(), user.getStatus(),
                effective.name(), effective.getLabel(),
                // 库里的角色已不同于 token = 登录之后被管理员调整过，前端据此提示重新登录
                Role.of(user.getRole()) != effective));
    }

    @PostMapping("/password")
    public ApiResponse<Boolean> changePassword(@Valid @RequestBody ChangePasswordRequest req,
                                               HttpServletRequest request) {
        CurrentUser current = UserContext.get();
        if (current == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        if (!req.getNewPassword().equals(req.getConfirmPassword())) {
            throw new BizException(400, "两次输入的新密码不一致");
        }
        UserEntity user = userMapper.selectById(current.getId());
        if (user == null || !passwordService.matchesAndUpgrade(user, req.getCurrentPassword())) {
            throw new BizException(400, "原密码错误");
        }
        if (req.getCurrentPassword().equals(req.getNewPassword())) {
            throw new BizException(400, "新密码不能与原密码相同");
        }
        String token = bearerToken(request);
        if (token == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        // 先吊销旧令牌，成功后才写入新密码，避免吊销失败时出现密码已改但会话仍有效。
        tokenRevocationService.revoke(token, tokenService.parseClaims(token));
        userMapper.updatePassword(user.getId(), passwordService.encode(req.getNewPassword()));
        // 改密后所有设备的保持登录一并作废：改了密码还免登录续期，等于改密没改
        rememberMeService.revokeUser(user.getId());
        return ApiResponse.ok(true);
    }

    @PostMapping("/logout")
    public ApiResponse<Boolean> logout(HttpServletRequest request, HttpServletResponse response) {
        // 服务端吊销（审计 M-1）：前端清掉本地 token 还不够，旧 token 必须在服务端也失效
        String token = bearerToken(request);
        if (token != null) {
            try {
                revokeToken(token);
            } catch (Exception ignored) {
                // token 已过期或非法时无需吊销，登出照样成功
            }
        }
        // 保持登录凭证也要作废：只清 token 不清 Cookie，刷新一下又自动登回来了
        try {
            rememberMeService.clear(request, response);
        } catch (Exception ignored) {
            // 凭证清理失败不阻断登出，Cookie 本身也会被 maxAge=0 覆盖
        }
        return ApiResponse.ok(true);
    }

    private void revokeToken(String token) {
        tokenRevocationService.revoke(token, tokenService.parseClaims(token));
    }

    private static String bearerToken(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            return null;
        }
        String token = auth.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    /**
     * 取真实来访 IP。
     * application.yml 里开了 server.forward-headers-strategy=framework，
     * Spring 已经解析过 X-Forwarded-For，所以直接 getRemoteAddr 即可。
     */
    private static String clientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String ip = request.getRemoteAddr();
        return ip == null || ip.isBlank() ? "unknown" : ip.trim();
    }
}
