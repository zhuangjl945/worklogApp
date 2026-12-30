package com.zjl.worklog.ticket.mapper;

import com.zjl.worklog.ticket.dto.TicketDeviceItem;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import com.zjl.worklog.ticket.dto.TicketSatisfactionSummary;
import com.zjl.worklog.ticket.dto.TicketSatisfactionTrend;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ServiceTicketMapper {

    int insert(ServiceTicketEntity entity);

    /** 按主键查（不做用户隔离，科室边界由 TicketService 校验） */
    ServiceTicketEntity selectById(@Param("id") Long id);

    /** 按对外单号查，供手机端凭单号+令牌查进度 */
    ServiceTicketEntity selectByNo(@Param("ticketNo") String ticketNo);

    boolean hasDeviceGrant(@Param("hash") String hash);

    int bindDevice(@Param("hash") String hash, @Param("ticketNo") String ticketNo,
                   @Param("days") int days);

    List<TicketDeviceItem> listDeviceTickets(@Param("hash") String hash);

    ServiceTicketEntity selectDeviceTicket(@Param("hash") String hash, @Param("ticketNo") String ticketNo);

    int forgetDeviceTicket(@Param("hash") String hash, @Param("ticketNo") String ticketNo);

    long count(@Param("deptId") Long deptId,
               @Param("statusList") List<Integer> statusList,
               @Param("categoryId") Long categoryId,
               @Param("assigneeId") Long assigneeId,
               @Param("keyword") String keyword,
               @Param("overdue") Boolean overdue,
               @Param("createTimeFrom") LocalDateTime createTimeFrom,
               @Param("createTimeTo") LocalDateTime createTimeTo);

    List<ServiceTicketEntity> selectPage(@Param("offset") long offset,
                                        @Param("size") long size,
                                        @Param("deptId") Long deptId,
                                        @Param("statusList") List<Integer> statusList,
                                        @Param("categoryId") Long categoryId,
                                        @Param("assigneeId") Long assigneeId,
                                        @Param("keyword") String keyword,
                                        @Param("overdue") Boolean overdue,
                                        @Param("createTimeFrom") LocalDateTime createTimeFrom,
                                        @Param("createTimeTo") LocalDateTime createTimeTo);

    /**
     * 带前置状态条件的更新（乐观并发）：只有当前状态仍在 expectedStatusList 内才会更新成功。
     * 返回 0 表示状态已被他人改变，调用方必须据此提示刷新，绝不能盲目成功。
     */
    int updateStatusCas(@Param("id") Long id,
                        @Param("expectedStatusList") List<Integer> expectedStatusList,
                        @Param("toStatus") Integer toStatus,
                        @Param("assigneeId") Long assigneeId,
                        @Param("assigneeName") String assigneeName,
                        @Param("acceptTime") LocalDateTime acceptTime,
                        @Param("doneTime") LocalDateTime doneTime,
                        @Param("closeTime") LocalDateTime closeTime);

    /** 回填受理时生成的工作记录ID */
    int bindWorkRecord(@Param("id") Long id, @Param("workRecordId") Long workRecordId);

    /** 报修人退回时清空完成时间，否则列表会继续显示上一次的处理完成时间 */
    int clearDoneTime(@Param("id") Long id);

    /**
     * 自动确认扫描：取「待报修人确认」且标记完成时间早于 deadline 的工单ID。
     *
     * <p>这里只负责筛选、不负责改状态：状态跃迁由调用方逐条带前置条件 CAS，
     * 好让「报修人刚好在这一刻点了还没解决」能赢过定时任务。
     */
    List<Long> selectConfirmTimeoutIds(@Param("deadline") LocalDateTime deadline,
                                       @Param("limit") int limit);

    /**
     * 超时催办扫描：仍待受理、已过最晚受理时刻、紧急度在名单内、催办次数未到上限，
     * 且距上次催办已隔满 intervalMinutes 的工单。
     *
     * <p>只负责筛选；「这一轮由谁推送」由 {@link #claimRemind} 带前置值 CAS 决定，
     * 多实例同时扫到同一条时只有一个能抢到。
     */
    List<ServiceTicketEntity> selectRemindCandidates(@Param("urgencyCodes") List<Integer> urgencyCodes,
                                                     @Param("intervalMinutes") int intervalMinutes,
                                                     @Param("maxCount") int maxCount,
                                                     @Param("limit") int limit);

    /**
     * 抢占一次催办推送权：次数 +1、刷新催办时间。
     * 带「仍待受理 + 次数与上次时间仍是扫描时看到的值」前置条件，
     * 返回 0 表示已被他人受理/退回或被另一实例抢先催办，调用方必须跳过。
     */
    int claimRemind(@Param("id") Long id,
                    @Param("expectedCount") int expectedCount,
                    @Param("expectedLastRemindTime") LocalDateTime expectedLastRemindTime,
                    @Param("remindTime") LocalDateTime remindTime);
    /** 报修人评价 */
    int updateRating(@Param("id") Long id,
                     @Param("rating") Integer rating,
                     @Param("ratingComment") String ratingComment);

    /**
     * 回填对外单号。
     *
     * <p>单号是「自增 ID + 基数」，必须先插入拿到 ID 才能算出来，所以插入时 ticket_no 留空。
     * 调用方必须和 insert 处在同一个事务里，否则会出现没有单号的工单。
     */
    int updateTicketNo(@Param("id") Long id, @Param("ticketNo") String ticketNo);

    /** 渠道当日提交数，用于渠道日配额兜底（内存限流重启会清零，这条不会） */
    long countTodayByChannel(@Param("channelId") Long channelId);
    TicketSatisfactionSummary satisfactionSummary(@Param("deptId") Long deptId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
    List<TicketSatisfactionTrend> satisfactionTrend(@Param("deptId") Long deptId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
