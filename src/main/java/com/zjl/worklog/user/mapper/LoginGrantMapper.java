package com.zjl.worklog.user.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 保持登录长效凭证（user_login_grant）：库里只有 SHA-256 摘要，没有明文。
 * 语义与工单设备授权 ticket_device_grant 一致，只是归属对象从工单换成了用户。
 */
@Mapper
public interface LoginGrantMapper {

    /** 签发：同一凭证重复下发时只刷新有效期 */
    int insert(@Param("hash") String hash, @Param("userId") Long userId, @Param("days") int days);

    /** 按摘要查归属用户；已过期的一律查不到 */
    Long selectUserIdByHash(@Param("hash") String hash);

    /** 滑动续期：只对仍有效的凭证生效 */
    int renew(@Param("hash") String hash, @Param("days") int days);

    /** 退出登录：作废当前浏览器这一张凭证 */
    int deleteByHash(@Param("hash") String hash);

    /** 改密 / 禁用 / 调整角色等：作废该用户全部设备上的保持登录 */
    int deleteByUserId(@Param("userId") Long userId);

    /** 定期清理过期行，防止只增不减 */
    int deleteExpired();
}