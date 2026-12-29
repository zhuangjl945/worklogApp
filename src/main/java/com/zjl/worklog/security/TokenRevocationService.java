package com.zjl.worklog.security;

import com.zjl.worklog.user.mapper.LoginGrantMapper;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Date;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JWT 吊销（安全审计 M-1）：退出登录、重置口令、禁用账号、调整角色/科室后，
 * 旧 token 必须在服务端立即失效，而不是只靠前端删掉本地存储。
 *
 * <p>两层吊销：
 * <ul>
 *   <li>按 token：登出时登记 SHA-256(token) → 过期时间，精确作废这一张；</li>
 *   <li>按用户：管理动作登记 userId → 时间界，签发时间早于界的全部作废（强制下线）。</li>
 * </ul>
 *
 * <p>放在内存与 LoginGuard / TicketFormTokenService 同一套架构假设：单实例部署。
 * 重启会丢失吊销记录（token 自身仍有有效期兜底）；将来多实例部署时换成 Redis 实现，
 * 调用方只依赖 revoke / revokeUser / isRevoked 三个方法。
 */
@Service
public class TokenRevocationService {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);

    private final LoginGrantMapper loginGrantMapper;

    public TokenRevocationService(LoginGrantMapper loginGrantMapper) {
        this.loginGrantMapper = loginGrantMapper;
    }

    /** SHA-256(token) → token 过期时间戳（毫秒）；不落原文，日志/堆转储里拿不到可用凭证 */
    private final ConcurrentHashMap<String, Long> revokedTokens = new ConcurrentHashMap<>();

    /** userId → 吊销时间界（毫秒）：签发时间早于界的 token 一律视为已吊销 */
    private final ConcurrentHashMap<Long, Long> userNotBefore = new ConcurrentHashMap<>();

    private volatile long lastPurgeAt = System.currentTimeMillis();

    /** 登出：精确作废当前这张 token */
    public void revoke(String token, Claims claims) {
        purgeIfDue();
        Date exp = claims.getExpiration();
        long expMs = exp == null ? System.currentTimeMillis() + 24 * 3600 * 1000L : exp.getTime();
        revokedTokens.put(sha256(token), expMs);
    }

    /** 管理动作：作废该用户此前签发的全部 token（重置口令/禁用/改角色/改科室） */
    public void revokeUser(Long userId) {
        if (userId == null) {
            return;
        }
        purgeIfDue();
        userNotBefore.merge(userId, System.currentTimeMillis(), Math::max);
        // 保持登录凭证同批作废：只吊销内存里的 token，长效 Cookie 一续期就把强制下线绕过去了。
        // 删库失败只记日志不阻断管理动作（内存界仍然生效，且 refresh 会再校验账号状态）。
        try {
            loginGrantMapper.deleteByUserId(userId);
        } catch (Exception e) {
            log.warn("作废用户 {} 的保持登录凭证失败：{}", userId, e.getMessage());
        }
    }

    /** 过滤器每次认证时调用：命中任一层吊销即拒绝 */
    public boolean isRevoked(String token, Claims claims) {
        if (revokedTokens.containsKey(sha256(token))) {
            return true;
        }
        Long notBefore = userNotBefore.get(Long.valueOf(claims.getSubject()));
        if (notBefore == null) {
            return false;
        }
        Date issuedAt = claims.getIssuedAt();
        // 签发时间缺失的异常 token 从严处理；iat 精度为秒，与界同秒的旧 token 一并作废
        return issuedAt == null || issuedAt.getTime() < notBefore;
    }

    private void purgeIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastPurgeAt < 60_000L && revokedTokens.size() < 20000) {
            return;
        }
        lastPurgeAt = now;
        for (Map.Entry<String, Long> e : revokedTokens.entrySet()) {
            if (e.getValue() < now) {
                revokedTokens.remove(e.getKey());
            }
        }
        // 用户界超过一天（token 有效期上限）后不再有意义，清掉防膨胀
        for (Map.Entry<Long, Long> e : userNotBefore.entrySet()) {
            if (e.getValue() < now - 24 * 3600 * 1000L) {
                userNotBefore.remove(e.getKey());
            }
        }
    }

    private static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
