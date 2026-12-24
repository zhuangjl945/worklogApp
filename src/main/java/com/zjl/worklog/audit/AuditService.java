package com.zjl.worklog.audit;

import com.zjl.worklog.audit.entity.LoginLogEntity;
import com.zjl.worklog.audit.entity.OpLogEntity;
import com.zjl.worklog.audit.mapper.LoginLogMapper;
import com.zjl.worklog.audit.mapper.OpLogMapper;
import com.zjl.worklog.common.api.PageResponse;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 审计日志的写入与查询入口。
 *
 * <p>写入走单线程有界队列异步落库：审计不该拖慢业务请求，更不该因为日志表
 * 出问题把业务打挂。队列满了丢最旧的一条（DiscardOldestPolicy）——单机内部系统，
 * 极端拥塞时少几条日志可接受，把请求线程堵在日志上不可接受。
 *
 * <p>所有字段在请求线程里取好再入队（UserContext 是 ThreadLocal，
 * 出了请求线程就拿不到了），落库线程只负责 insert。
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final OpLogMapper opLogMapper;
    private final LoginLogMapper loginLogMapper;
    private final ThreadPoolExecutor writer;

    public AuditService(OpLogMapper opLogMapper, LoginLogMapper loginLogMapper) {
        this.opLogMapper = opLogMapper;
        this.loginLogMapper = loginLogMapper;
        this.writer = new ThreadPoolExecutor(
                1, 1, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2000),
                r -> {
                    Thread t = new Thread(r, "audit-log-writer");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
        this.writer.allowCoreThreadTimeOut(true);
    }

    /** 异步记一条操作日志。字段截断在调用方（OpLogFilter）完成。 */
    public void recordOp(OpLogEntity entity) {
        submit(() -> opLogMapper.insert(entity), "操作日志");
    }

    /** 异步记一条登录日志。成功失败都记；失败原因存业务提示原文。 */
    public void recordLogin(Long userId, String username, String realName,
                            String ip, String userAgent, boolean success, String failReason) {
        LoginLogEntity entity = new LoginLogEntity();
        entity.setUserId(userId);
        entity.setUsername(truncate(username, 64));
        entity.setRealName(truncate(realName, 64));
        entity.setIp(truncate(ip, 64));
        entity.setUserAgent(truncate(userAgent, 255));
        entity.setSuccess(success ? 1 : 0);
        entity.setFailReason(success ? null : truncate(failReason, 255));
        submit(() -> loginLogMapper.insert(entity), "登录日志");
    }

    public PageResponse<OpLogEntity> opLogPage(long page, long size, String keyword, String module,
                                               Integer success, LocalDateTime beginTime, LocalDateTime endTime) {
        long total = opLogMapper.countPage(keyword, module, success, beginTime, endTime);
        List<OpLogEntity> records = total == 0 ? List.of()
                : opLogMapper.selectPage((page - 1) * size, size, keyword, module, success, beginTime, endTime);
        return PageResponse.of(page, size, total, records);
    }

    public PageResponse<LoginLogEntity> loginLogPage(long page, long size, String keyword,
                                                     Integer success, LocalDateTime beginTime, LocalDateTime endTime) {
        long total = loginLogMapper.countPage(keyword, success, beginTime, endTime);
        List<LoginLogEntity> records = total == 0 ? List.of()
                : loginLogMapper.selectPage((page - 1) * size, size, keyword, success, beginTime, endTime);
        return PageResponse.of(page, size, total, records);
    }

    /**
     * 清理保留期之外的日志。分批删（每批 5000），避免一次大事务长时间锁表；
     * 上限 200 批兜底，删不完的下一轮继续。
     *
     * @return 本轮删除的总条数（两张表合计）
     */
    public int purgeBefore(LocalDateTime before) {
        int deleted = 0;
        for (int i = 0; i < 200; i++) {
            int n = opLogMapper.deleteBefore(before);
            deleted += n;
            if (n < 5000) {
                break;
            }
        }
        for (int i = 0; i < 200; i++) {
            int n = loginLogMapper.deleteBefore(before);
            deleted += n;
            if (n < 5000) {
                break;
            }
        }
        return deleted;
    }

    private void submit(Runnable task, String what) {
        try {
            writer.execute(() -> {
                try {
                    task.run();
                } catch (Exception e) {
                    // 表还没建、库临时不可用都只告警：审计失败不能影响业务
                    log.warn("{}落库失败：{}", what, e.getMessage());
                }
            });
        } catch (Exception e) {
            log.warn("{}入队失败：{}", what, e.getMessage());
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    @PreDestroy
    void shutdown() {
        writer.shutdown();
        try {
            // 给在途日志最多 5 秒落库，尽量别丢尾巴
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            writer.shutdownNow();
        }
    }
}