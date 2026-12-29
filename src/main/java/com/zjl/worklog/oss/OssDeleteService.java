package com.zjl.worklog.oss;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.zjl.worklog.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 删除 OSS 对象的唯一入口：先查业务引用，确认没人用再删。
 *
 * <p>登录用户和报修人（公开接口）都走这里，避免两套引用检查各写各的。
 */
@Service
public class OssDeleteService {

    private static final Logger log = LoggerFactory.getLogger(OssDeleteService.class);

    private final JdbcTemplate jdbcTemplate;
    /** endpoint/bucket/dir_prefix 页面值优先、配置文件兜底；AK 仍只来自配置文件/环境变量 */
    private final OssRuntimeConfig ossConfig;

    public OssDeleteService(JdbcTemplate jdbcTemplate, OssRuntimeConfig ossConfig) {
        this.jdbcTemplate = jdbcTemplate;
        this.ossConfig = ossConfig;
    }

    /**
     * @param keyOrUrl 完整地址或 objectKey
     * @param operator 日志用的操作者标识（用户名或 visitor:渠道码）
     */
    public void deleteUnreferenced(String keyOrUrl, String operator) {
        ensureOssConfigured();

        String k = OssKeys.toKey(keyOrUrl);
        if (!StringUtils.hasText(k)) {
            throw new BizException(400, "key 不能为空");
        }

        assertKeyAllowed(k);

        long refs = countObjectReferences(k);
        if (refs > 0) {
            log.warn("拒绝删除仍被引用的 OSS 对象: operator={} key={} refs={}", operator, k, refs);
            throw new BizException(40005, "该文件仍被业务记录引用，不能直接删除；请先在对应记录里移除附件");
        }

        OSS ossClient = new OSSClientBuilder().build(ossConfig.clientEndpoint(), ossConfig.accessKeyId(), ossConfig.accessKeySecret());
        try {
            ossClient.deleteObject(ossConfig.bucket(), k);
            log.info("OSS 对象已删除: operator={} key={}", operator, k);
            // 删除成功后清理上传登记行；失败只告警，不影响删除主流程
            try {
                jdbcTemplate.update("DELETE FROM oss_upload_registry WHERE object_key = ?", k);
            } catch (Exception ex) {
                log.warn("清理 OSS 上传登记失败 key={}: {}", k, ex.getMessage());
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("删除 OSS 对象失败: operator={} key={}", operator, k, e);
            throw new BizException(500, "删除 OSS 对象失败");
        } finally {
            try {
                ossClient.shutdown();
            } catch (Exception ignored) {
            }
        }
    }

    private long countObjectReferences(String key) {
        String like = "%" + escapeLike(key) + "%";
        Long total = jdbcTemplate.queryForObject(
                "SELECT (SELECT COUNT(1) FROM work_record WHERE deleted = 0 AND image_urls LIKE ?) "
                        + "+ (SELECT COUNT(1) FROM contract_main WHERE deleted = 0 AND contract_file_url LIKE ?) "
                        + "+ (SELECT COUNT(1) FROM service_ticket WHERE deleted = 0 AND image_urls LIKE ?) "
                        + "+ (SELECT COUNT(1) FROM service_ticket_log WHERE image_urls LIKE ?) "
                        // 巡检附件：明细行随草稿重存物理删除，软删的巡检单不再算引用
                        + "+ (SELECT COUNT(1) FROM inspection_record_item i "
                        + "     JOIN inspection_record r ON r.id = i.record_id AND r.deleted = 0 "
                        + "     WHERE i.image_urls LIKE ?)",
                Long.class, like, like, like, like, like);
        return total == null ? 0L : total;
    }

    static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private void ensureOssConfigured() {
        if (!StringUtils.hasText(ossConfig.accessKeyId()) || !StringUtils.hasText(ossConfig.accessKeySecret())) {
            throw new BizException(500, "OSS AccessKey 未配置");
        }
        if (!StringUtils.hasText(ossConfig.endpoint()) || !StringUtils.hasText(ossConfig.bucket())) {
            throw new BizException(500, "OSS endpoint/bucket 未配置");
        }
    }

    private void assertKeyAllowed(String key) {
        String prefix = ossConfig.dirPrefix();
        if (StringUtils.hasText(prefix) && !key.startsWith(prefix)) {
            throw new BizException(403, "不允许访问该对象");
        }
    }
}
