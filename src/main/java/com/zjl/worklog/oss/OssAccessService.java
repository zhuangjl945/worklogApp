package com.zjl.worklog.oss;

import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * OSS 对象读授权：登录只是门槛，能不能读要看业务归属。
 *
 * <p>授权顺序（任一命中即放行）：
 * <ol>
 *   <li>ADMIN 全量放行；</li>
 *   <li>工作记录引用：本人上传（user_id）或本科室（dept_id）可见；</li>
 *   <li>合同 / 工单 / 工单日志引用：本科室可见（fail-closed，科室为空一律拒绝）；</li>
 *   <li>都没有引用（刚上传还没保存）：只允许上传登记表里的上传者本人读。</li>
 * </ol>
 *
 * <p>LIKE 只做粗筛，取回后必须在 Java 端用 contains(key) 精确匹配，
 * 避免 key 恰好是另一个更长 key 的子串时误放行。
 */
@Service
public class OssAccessService {

    private static final Logger log = LoggerFactory.getLogger(OssAccessService.class);

    private final JdbcTemplate jdbcTemplate;

    public OssAccessService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** policy 签发成功后登记上传人；表缺失只告警不阻断上传（与审计模块同一套降级思路） */
    public void register(String key, CurrentUser cu) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO oss_upload_registry (object_key, user_id, dept_id) VALUES (?, ?, ?) "
                            + "ON DUPLICATE KEY UPDATE user_id = VALUES(user_id), dept_id = VALUES(dept_id)",
                    key, cu.getId(), cu.getDeptId());
        } catch (Exception e) {
            log.warn("OSS 上传登记失败（请执行 db/oss_upload_registry.sql 建表）key={}: {}", key, e.getMessage());
        }
    }

    /** 对象删除成功后清掉登记行；失败只告警，残留登记行不影响安全（引用检查仍是主门槛） */
    public void unregister(String key) {
        try {
            jdbcTemplate.update("DELETE FROM oss_upload_registry WHERE object_key = ?", key);
        } catch (Exception e) {
            log.warn("清理 OSS 上传登记失败 key={}: {}", key, e.getMessage());
        }
    }

    /**
     * 删除附加门槛：登记表里有明确上传人且不是本人（也非 ADMIN）时拒删。
     * 无登记行的历史对象放行，交给引用检查兜底。
     */
    public void assertDeletable(CurrentUser cu, String keyOrUrl) {
        if (cu.getRole() == Role.ADMIN) {
            return;
        }
        String key = OssKeys.toKey(keyOrUrl);
        try {
            List<Long> uploaders = jdbcTemplate.query(
                    "SELECT user_id FROM oss_upload_registry WHERE object_key = ?",
                    (rs, i) -> rs.getObject("user_id", Long.class), key);
            if (!uploaders.isEmpty() && uploaders.get(0) != null && !uploaders.get(0).equals(cu.getId())) {
                throw new BizException(40300, "只能删除自己上传的文件");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("查询 OSS 上传登记失败 key={}: {}", key, e.getMessage());
        }
    }

    /** 单个对象的读授权 */
    public boolean canRead(CurrentUser cu, String key) {
        if (cu.getRole() == Role.ADMIN) {
            return true;
        }
        return filterReadable(cu, Collections.singletonList(key)).contains(key);
    }

    /**
     * 批量过滤可读 key：每张引用表只发一条 OR-LIKE 查询，登记表一条 IN 查询，
     * 200 个 key 也只有 5 条 SQL，不会随 key 数量线性放大。
     */
    public Set<String> filterReadable(CurrentUser cu, Collection<String> keys) {
        Set<String> pending = new LinkedHashSet<>(keys);
        Set<String> readable = new LinkedHashSet<>();
        if (pending.isEmpty()) {
            return readable;
        }
        if (cu.getRole() == Role.ADMIN) {
            readable.addAll(pending);
            return readable;
        }
        Object[] likes = pending.stream()
                .map(k -> "%" + OssDeleteService.escapeLike(k) + "%")
                .toArray();
        Long myId = cu.getId();
        Long myDept = cu.getDeptId();

        // 工作记录：本人或本科室
        String orImage = orLike("image_urls", likes.length);
        jdbcTemplate.query(
                "SELECT user_id, dept_id, image_urls FROM work_record WHERE deleted = 0 AND (" + orImage + ")",
                rs -> {
                    String urls = rs.getString("image_urls");
                    Long owner = rs.getObject("user_id", Long.class);
                    Long dept = rs.getObject("dept_id", Long.class);
                    boolean mine = myId != null && myId.equals(owner);
                    boolean sameDept = myDept != null && myDept.equals(dept);
                    if (mine || sameDept) {
                        markContained(pending, readable, urls);
                    }
                }, likes);

        // 合同附件：本科室
        jdbcTemplate.query(
                "SELECT dept_id, contract_file_url FROM contract_main WHERE deleted = 0 AND ("
                        + orLike("contract_file_url", likes.length) + ")",
                rs -> {
                    Long dept = rs.getObject("dept_id", Long.class);
                    if (myDept != null && myDept.equals(dept)) {
                        markContained(pending, readable, rs.getString("contract_file_url"));
                    }
                }, likes);

        // 工单图片：本科室
        jdbcTemplate.query(
                "SELECT dept_id, image_urls FROM service_ticket WHERE deleted = 0 AND (" + orImage + ")",
                rs -> {
                    Long dept = rs.getObject("dept_id", Long.class);
                    if (myDept != null && myDept.equals(dept)) {
                        markContained(pending, readable, rs.getString("image_urls"));
                    }
                }, likes);

        // 工单日志图片：按所属工单的科室
        jdbcTemplate.query(
                "SELECT t.dept_id AS dept_id, l.image_urls AS image_urls FROM service_ticket_log l "
                        + "JOIN service_ticket t ON t.id = l.ticket_id AND t.deleted = 0 "
                        + "WHERE (" + orLike("l.image_urls", likes.length) + ")",
                rs -> {
                    Long dept = rs.getObject("dept_id", Long.class);
                    if (myDept != null && myDept.equals(dept)) {
                        markContained(pending, readable, rs.getString("image_urls"));
                    }
                }, likes);

        // 巡检附件：共享值班台账语义（巡检单全员可查），被未删巡检单引用即全员可读
        jdbcTemplate.query(
                "SELECT i.image_urls AS image_urls FROM inspection_record_item i "
                        + "JOIN inspection_record r ON r.id = i.record_id AND r.deleted = 0 "
                        + "WHERE (" + orLike("i.image_urls", likes.length) + ")",
                rs -> {
                    markContained(pending, readable, rs.getString("image_urls"));
                }, likes);

        // 无任何业务引用时，回落到上传登记表：只有上传者本人可读
        try {
            String in = String.join(",", Collections.nCopies(pending.size(), "?"));
            jdbcTemplate.query(
                    "SELECT object_key, user_id FROM oss_upload_registry WHERE object_key IN (" + in + ")",
                    rs -> {
                        Long owner = rs.getObject("user_id", Long.class);
                        if (myId != null && myId.equals(owner)) {
                            readable.add(rs.getString("object_key"));
                        }
                    }, pending.toArray());
        } catch (Exception e) {
            log.warn("查询 OSS 上传登记失败（未保存的新上传文件将暂不可读）: {}", e.getMessage());
        }
        return readable;
    }

    private static String orLike(String column, int count) {
        return String.join(" OR ", Collections.nCopies(count, column + " LIKE ?"));
    }

    /** LIKE 粗筛后精确匹配：urls 里真的包含这个 key 才算引用 */
    private static void markContained(Set<String> pending, Set<String> readable, String urls) {
        if (urls == null || urls.isEmpty()) {
            return;
        }
        for (String key : pending) {
            if (!readable.contains(key) && urls.contains(key)) {
                readable.add(key);
            }
        }
    }
}
