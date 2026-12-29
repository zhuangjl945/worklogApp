package com.zjl.worklog.oss;

import com.zjl.worklog.config.SysConfigService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;

/**
 * OSS 连接参数的运行期统一读取入口：页面值优先，application.yml 兜底。
 *
 * <p>endpoint / bucket / dir_prefix 取「参数配置 → OSS 存储」的当前值，
 * 页面留空或没登记时回落配置文件；AccessKey 属凭证，仍只从配置文件/环境变量读取，
 * 不进参数页、不进数据库。
 *
 * <p>与 DingTalkNotifyService 的 effectiveWebhook 同一套模式。所有消费方每次请求
 * 现取现建 OSSClient，参数保存后 {@link SysConfigService#invalidate()} 即刻生效，不用重启。
 */
@Service
public class OssRuntimeConfig {

    /** 参数配置分组：OSS 存储 */
    public static final String GROUP_OSS = "oss";
    public static final String KEY_ENDPOINT = "endpoint";
    public static final String KEY_BUCKET = "bucket";
    public static final String KEY_DIR_PREFIX = "dir_prefix";

    private final SysConfigService sysConfig;

    @Value("${aliyun.oss.endpoint:}")
    private String ymlEndpoint;

    @Value("${aliyun.oss.bucket:}")
    private String ymlBucket;

    @Value("${aliyun.oss.dir-prefix:}")
    private String ymlDirPrefix;

    @Value("${aliyun.oss.access-key-id:}")
    private String accessKeyId;

    @Value("${aliyun.oss.access-key-secret:}")
    private String accessKeySecret;

    public OssRuntimeConfig(SysConfigService sysConfig) {
        this.sysConfig = sysConfig;
    }

    /** 原始 endpoint（可能带 http(s):// 前缀），页面值优先 */
    public String endpoint() {
        return sysConfig.getString(GROUP_OSS, KEY_ENDPOINT, ymlEndpoint);
    }

    public String bucket() {
        return sysConfig.getString(GROUP_OSS, KEY_BUCKET, ymlBucket);
    }

    /** 已规范化的目录前缀：去掉开头 /、补结尾 /；未配置为空串 */
    public String dirPrefix() {
        return normalizeDir(sysConfig.getString(GROUP_OSS, KEY_DIR_PREFIX, ymlDirPrefix));
    }

    public String accessKeyId() {
        return accessKeyId;
    }

    public String accessKeySecret() {
        return accessKeySecret;
    }

    /** 供 OSSClient 使用的 endpoint：无协议时补 https:// */
    public String clientEndpoint() {
        String e = endpoint();
        e = e == null ? "" : e.trim();
        if (e.startsWith("http://") || e.startsWith("https://")) return e;
        return "https://" + e;
    }

    /** 拼虚拟主机域名用的裸主机名（不带协议） */
    public String endpointHost() {
        String e = endpoint();
        e = e == null ? "" : e.trim();
        if (e.startsWith("http://") || e.startsWith("https://")) {
            try {
                String host = URI.create(e).getHost();
                return host != null ? host : e.replaceFirst("^https?://", "");
            } catch (Exception ignored) {
                return e.replaceFirst("^https?://", "");
            }
        }
        return e;
    }

    /** 目录前缀规范化：去开头 /、补结尾 /，与既有各处 normalizeDir 语义一致 */
    public static String normalizeDir(String dir) {
        if (!StringUtils.hasText(dir)) return "";
        String d = dir.trim();
        if (d.startsWith("/")) d = d.substring(1);
        if (!d.isEmpty() && !d.endsWith("/")) d = d + "/";
        return d;
    }
}