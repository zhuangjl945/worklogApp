package com.zjl.worklog.oss;

import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.GetObjectRequest;
import com.aliyun.oss.model.MatchMode;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.PolicyConditions;
import com.aliyun.oss.model.ResponseHeaderOverrides;
import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.config.SysConfigService;
import com.zjl.worklog.security.CurrentUser;
import com.zjl.worklog.security.UserContext;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/oss")
public class OssController {

    private static final Logger log = LoggerFactory.getLogger(OssController.class);

    private static final Set<String> ALLOWED_EXT = Set.of(
            "pdf", "jpg", "jpeg", "png", "gif", "webp", "doc", "docx"
    );

    @Value("${aliyun.oss.endpoint}")
    private String endpoint;

    @Value("${aliyun.oss.bucket}")
    private String bucket;

    @Value("${aliyun.oss.access-key-id}")
    private String accessKeyId;

    @Value("${aliyun.oss.access-key-secret}")
    private String accessKeySecret;

    @Value("${aliyun.oss.dir-prefix:}")
    private String dirPrefix;

    /** 流式代理单文件上限（默认 100MB）：超限直接拒绝，避免超大对象拖垮连接与带宽 */
    @Value("${aliyun.oss.max-proxy-bytes:104857600}")
    private long maxProxyBytes;

    /** 删除走 {@link OssDeleteService}，这里只做登录门槛。 */
    @Autowired
    private SysConfigService sysConfig;
    @Autowired
    private OssDeleteService ossDeleteService;
    @Autowired
    private OssAccessService ossAccessService;


    @GetMapping("/policy")
    public ApiResponse<Map<String, Object>> policy(
            @RequestParam(required = false) String dir,
            @RequestParam(required = false) String filename,
            @RequestParam(required = false) String contentType
    ) {
        CurrentUser cu = requireLogin();
        ensureOssConfigured();

        // 扩展名必须命中白名单：extensionOf 对非法扩展名返回空串，这里直接拒绝
        String ext = extensionOf(filename);
        if (!StringUtils.hasText(ext) || !ALLOWED_EXT.contains(ext)) {
            throw new BizException(40001, "仅支持上传 pdf/jpg/jpeg/png/gif/webp/doc/docx 文件");
        }
        // 类型由服务端按扩展名统一决定，忽略客户端传入的 contentType，
        // 防止伪造 text/html 等类型上传后在 OSS 域下形成存储型 XSS
        String resolvedType = mimeFromExt(ext);
        // 图片内联展示；pdf/office 一律按附件下载，预览走 /preview-url 的服务端嗅探
        String contentDisposition = resolvedType.startsWith("image/") ? "inline" : "attachment";

        String resolvedDir = normalizeDir(dirPrefix) + normalizeDir(dir);

        LocalDate now = LocalDate.now();
        String objectKeyPrefix = resolvedDir
                + now.getYear() + "/"
                + String.format("%02d", now.getMonthValue()) + "/";

        String objectName = UUID.randomUUID().toString().replace("-", "");
        if (StringUtils.hasText(ext)) {
            objectName = objectName + "." + ext;
        }
        String key = objectKeyPrefix + objectName;

        long expireSeconds = 30;
        long expireEndTime = System.currentTimeMillis() + expireSeconds * 1000;
        var expiration = new Date(expireEndTime);

        OSS ossClient = new OSSClientBuilder().build(ossClientEndpoint(), accessKeyId, accessKeySecret);
        try {
            PolicyConditions conditions = new PolicyConditions();
            conditions.addConditionItem(PolicyConditions.COND_KEY, key);
            // 大小上限取「参数配置 → 文件上传」的当前值（已夹到 1~50MB），不再硬编码
            long maxBytes = sysConfig.maxUploadBytes();
            conditions.addConditionItem(PolicyConditions.COND_CONTENT_LENGTH_RANGE, 0, maxBytes);
            conditions.addConditionItem(MatchMode.Exact, "Content-Type", resolvedType);
            conditions.addConditionItem(MatchMode.Exact, "Content-Disposition", contentDisposition);
            conditions.addConditionItem(MatchMode.Exact, "success_action_status", "200");

            String postPolicy = ossClient.generatePostPolicy(expiration, conditions);
            byte[] binaryData = postPolicy.getBytes(StandardCharsets.UTF_8);
            String encodedPolicy = Base64.getEncoder().encodeToString(binaryData);
            String postSignature = ossClient.calculatePostSignature(postPolicy);

            String host = "https://" + bucket + "." + endpointHost();
            String url = host + "/" + key;

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("host", host);
            resp.put("accessKeyId", accessKeyId);
            resp.put("policy", encodedPolicy);
            resp.put("signature", postSignature);
            resp.put("key", key);
            resp.put("expire", expireEndTime / 1000);
            resp.put("url", url);
            resp.put("contentType", resolvedType);
            resp.put("contentDisposition", contentDisposition);

            // 登记上传人：还没保存进业务记录的新文件，只有上传者本人可读/可删
            ossAccessService.register(key, cu);
            return ApiResponse.ok(resp);
        } finally {
            shutdownQuietly(ossClient);
        }
    }

    @GetMapping("/preview-url")
    public ApiResponse<Map<String, Object>> previewUrl(@RequestParam String url) {
        CurrentUser cu = requireLogin();
        ensureOssConfigured();

        String key = extractKey(url);
        assertKeyAllowed(key);
        // 读授权：登录只是门槛，还要命中业务归属或上传登记，防止水平越权读他人附件
        if (!ossAccessService.canRead(cu, key)) {
            throw new BizException(40300, "无权访问该文件");
        }

        OSS ossClient = new OSSClientBuilder().build(ossClientEndpoint(), accessKeyId, accessKeySecret);
        try {
            // 只取前 16 字节做魔数嗅探，不再把整个对象读进堆内存
            byte[] head = readObjectHead(ossClient, key);
            String contentType = resolveContentType(head, key);
            String ext = extensionOf(key);
            String kind = kindOf(contentType, ext);
            boolean previewable = "pdf".equals(kind) || "image".equals(kind);
            String downloadName = suggestedFilename(key, ext, contentType);

            Date expiration = new Date(System.currentTimeMillis() + 10 * 60 * 1000L);
            GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(bucket, key, HttpMethod.GET);
            request.setExpiration(expiration);
            ResponseHeaderOverrides overrides = new ResponseHeaderOverrides();
            overrides.setContentType(contentType);
            overrides.setContentDisposition(previewable ? "inline" : "attachment");
            request.setResponseHeaders(overrides);

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("url", OssKeys.preferHttps(ossClient.generatePresignedUrl(request).toString()));
            resp.put("contentType", contentType);
            resp.put("kind", kind);
            resp.put("previewable", previewable);
            resp.put("filename", downloadName);
            return ApiResponse.ok(resp);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("生成预览地址失败", e);
            throw new BizException(500, "生成预览地址失败");
        } finally {
            shutdownQuietly(ossClient);
        }
    }

    @GetMapping("/file")
    public void file(@RequestParam String url, HttpServletResponse response) {
        CurrentUser cu = requireLogin();
        ensureOssConfigured();

        String key = extractKey(url);
        assertKeyAllowed(key);
        // 读授权：与 preview-url 同一套归属校验
        if (!ossAccessService.canRead(cu, key)) {
            throw new BizException(40300, "无权访问该文件");
        }

        OSS ossClient = new OSSClientBuilder().build(ossClientEndpoint(), accessKeyId, accessKeySecret);
        OSSObject object = null;
        try {
            object = ossClient.getObject(bucket, key);
            long contentLength = object.getObjectMetadata().getContentLength();
            if (contentLength > maxProxyBytes) {
                throw new BizException(40001, "文件超过在线查看大小上限");
            }
            try (InputStream in = object.getObjectContent()) {
                // 先读 16 字节做魔数嗅探，其余内容流式转发，避免整文件进堆内存
                byte[] head = in.readNBytes(16);
                String contentType = resolveContentType(head, key);
                String ext = extensionOf(key);
                String kind = kindOf(contentType, ext);
                boolean previewable = "pdf".equals(kind) || "image".equals(kind);
                String downloadName = suggestedFilename(key, ext, contentType);

                response.setStatus(200);
                response.setContentType(contentType);
                response.setContentLengthLong(contentLength);
                response.setHeader("Content-Disposition",
                        (previewable ? "inline" : "attachment")
                                + "; filename=\"" + asciiFilename(downloadName) + "\"");
                response.setHeader("Cache-Control", "private, max-age=60");
                response.setHeader("X-Content-Type-Options", "nosniff");
                var out = response.getOutputStream();
                out.write(head);
                in.transferTo(out);
                out.flush();
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("读取预览文件失败 key={}", key, e);
            throw new BizException(500, "读取文件失败");
        } finally {
            if (object != null) {
                try {
                    object.close();
                } catch (Exception ignored) {
                }
            }
            shutdownQuietly(ossClient);
        }
    }

    /**
     * 删除 OSS 对象。
     *
     * <p>登录用户即可调，真正的保险在引用检查：仍被工作记录/合同等引用的 key 一律拒删。
     * 刚上传、还没点保存的图片不在任何业务行里，上传人必须能自己撤掉，否则表单上会留下删不掉的裂图。
     * 成功和被拒都记日志，事后可追责到具体的人。
     */
    @DeleteMapping("/object")
    public ApiResponse<Boolean> deleteObject(@RequestParam String key) {
        CurrentUser cu = requireLogin();
        // 登记表有明确上传人时只允许本人（或 ADMIN）删除；历史对象仍由引用检查兜底
        ossAccessService.assertDeletable(cu, key);
        ossDeleteService.deleteUnreferenced(key, cu.getUsername() + "/" + cu.getId());
        return ApiResponse.ok(true);
    }

    private void ensureOssConfigured() {
        if (!StringUtils.hasText(accessKeyId) || !StringUtils.hasText(accessKeySecret)) {
            throw new BizException(500, "OSS AccessKey 未配置");
        }
        if (!StringUtils.hasText(endpoint) || !StringUtils.hasText(bucket)) {
            throw new BizException(500, "OSS endpoint/bucket 未配置");
        }
    }

    private void assertKeyAllowed(String key) {
        String prefix = normalizeDir(dirPrefix);
        if (StringUtils.hasText(prefix) && !key.startsWith(prefix)) {
            throw new BizException(403, "不允许访问该对象");
        }
    }

    private String ossClientEndpoint() {
        String e = endpoint == null ? "" : endpoint.trim();
        if (e.startsWith("http://") || e.startsWith("https://")) return e;
        return "https://" + e;
    }

    private String endpointHost() {
        String e = endpoint == null ? "" : endpoint.trim();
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

    private String extractKey(String fileUrl) {
        if (!StringUtils.hasText(fileUrl)) {
            throw new BizException(400, "url 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(fileUrl.trim());
        } catch (Exception e) {
            throw new BizException(400, "非法文件地址");
        }
        String host = uri.getHost();
        String path = uri.getRawPath();
        if (!StringUtils.hasText(path)) {
            throw new BizException(400, "非法文件地址");
        }
        if (path.startsWith("/")) path = path.substring(1);
        try {
            path = URLDecoder.decode(path, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        if (!StringUtils.hasText(path)) {
            throw new BizException(400, "非法文件地址");
        }

        String hostLc = host == null ? "" : host.toLowerCase(Locale.ROOT);
        String virtualHost = (bucket + "." + endpointHost()).toLowerCase(Locale.ROOT);
        String endpointLc = endpointHost().toLowerCase(Locale.ROOT);
        String bucketLc = bucket.toLowerCase(Locale.ROOT);

        if (hostLc.equals(virtualHost) || hostLc.startsWith(bucketLc + ".")) {
            return path;
        }
        if (hostLc.equals(endpointLc) || hostLc.endsWith(".aliyuncs.com")) {
            String prefix = bucket + "/";
            if (path.startsWith(prefix) || path.startsWith(bucketLc + "/")) {
                return path.substring(path.indexOf('/') + 1);
            }
            if (path.startsWith(normalizeDir(dirPrefix))) {
                return path;
            }
        }
        log.warn("拒绝预览地址 host={} expected={} path={}", host, virtualHost, path);
        throw new BizException(400, "非法文件地址");
    }

    /**
     * Range GET 只取对象前 16 字节用于魔数嗅探。
     * 0 字节对象会让 OSS 返回 InvalidRange，此时返回空数组按「无法嗅探」处理。
     */
    private byte[] readObjectHead(OSS ossClient, String key) {
        GetObjectRequest request = new GetObjectRequest(bucket, key);
        request.setRange(0, 15);
        OSSObject object = null;
        try {
            object = ossClient.getObject(request);
            try (InputStream in = object.getObjectContent()) {
                return in.readNBytes(16);
            }
        } catch (OSSException e) {
            if ("InvalidRange".equals(e.getErrorCode())) {
                return new byte[0];
            }
            log.warn("读取 OSS 对象头失败 key={} code={}", key, e.getErrorCode());
            throw new BizException(404, "文件不存在或无法读取");
        } catch (Exception e) {
            log.warn("读取 OSS 对象头失败 key={}", key, e);
            throw new BizException(404, "文件不存在或无法读取");
        } finally {
            if (object != null) {
                try {
                    object.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String resolveContentType(byte[] data, String key) {
        String sniffed = detectMime(data);
        String ext = extensionOf(key);
        return firstNonBlank(sniffed, mimeFromExt(ext), "application/octet-stream");
    }

    private static String detectMime(byte[] head) {
        if (head == null || head.length < 4) return null;
        if (head[0] == 0x25 && head[1] == 0x50 && head[2] == 0x44 && head[3] == 0x46) {
            return "application/pdf";
        }
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if ((head[0] & 0xFF) == 0x89 && head[1] == 0x50 && head[2] == 0x4E && head[3] == 0x47) {
            return "image/png";
        }
        if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8') {
            return "image/gif";
        }
        if (head.length >= 12
                && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "image/webp";
        }
        if ((head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF
                && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) {
            return "application/msword";
        }
        if (head[0] == 'P' && head[1] == 'K') {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        return null;
    }

    private static String mimeFromExt(String ext) {
        if (!StringUtils.hasText(ext)) return null;
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> null;
        };
    }

    private static String kindOf(String contentType, String ext) {
        String t = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (t.contains("pdf") || "pdf".equals(ext)) return "pdf";
        if (t.startsWith("image/") || Set.of("jpg", "jpeg", "png", "gif", "webp").contains(ext == null ? "" : ext)) {
            return "image";
        }
        if (t.contains("word") || t.contains("officedocument") || "doc".equals(ext) || "docx".equals(ext)) {
            return "office";
        }
        return "other";
    }

    private static String extensionOf(String name) {
        if (!StringUtils.hasText(name)) return "";
        String n = name.trim();
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        int q = n.indexOf('?');
        if (q >= 0) n = n.substring(0, q);
        int dot = n.lastIndexOf('.');
        if (dot < 0 || dot == n.length() - 1) return "";
        String ext = n.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXT.contains(ext)) return "";
        return ext;
    }

    private static String suggestedFilename(String key, String ext, String contentType) {
        String base = "attachment";
        if (StringUtils.hasText(key)) {
            int slash = key.lastIndexOf('/');
            String last = slash >= 0 ? key.substring(slash + 1) : key;
            if (StringUtils.hasText(last) && last.contains(".")) {
                return last;
            }
        }
        String inferred = StringUtils.hasText(ext) ? ext : extFromMime(contentType);
        return StringUtils.hasText(inferred) ? base + "." + inferred : base;
    }

    private static String extFromMime(String contentType) {
        if (!StringUtils.hasText(contentType)) return "";
        return switch (contentType.toLowerCase(Locale.ROOT)) {
            case "application/pdf" -> "pdf";
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "application/msword" -> "doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx";
            default -> "";
        };
    }

    private static String asciiFilename(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= 32 && c < 127 && c != '"' && c != '\\') sb.append(c);
            else sb.append('_');
        }
        return sb.isEmpty() ? "file" : sb.toString();
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (StringUtils.hasText(v)) return v.trim();
        }
        return null;
    }

    private String normalizeDir(String dir) {
        if (!StringUtils.hasText(dir)) return "";
        String d = dir.trim();
        if (d.startsWith("/")) d = d.substring(1);
        if (!d.isEmpty() && !d.endsWith("/")) d = d + "/";
        return d;
    }

    private CurrentUser requireLogin() {
        CurrentUser cu = UserContext.get();
        if (cu == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        return cu;
    }

    private static void shutdownQuietly(OSS ossClient) {
        if (ossClient == null) return;
        try {
            ossClient.shutdown();
        } catch (Exception ignored) {
        }
    }
}
