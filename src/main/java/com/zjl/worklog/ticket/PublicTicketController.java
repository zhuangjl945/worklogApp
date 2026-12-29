package com.zjl.worklog.ticket;

import com.zjl.worklog.common.api.ApiResponse;
import com.zjl.worklog.common.exception.BizException;
import com.zjl.worklog.oss.OssPolicyService;
import com.zjl.worklog.ticket.dto.PublicSubmitRequest;
import com.zjl.worklog.ticket.dto.TicketMetaView;
import com.zjl.worklog.ticket.dto.TicketPublicView;
import com.zjl.worklog.ticket.entity.ServiceTicketEntity;
import com.zjl.worklog.ticket.entity.TicketChannelEntity;
import com.zjl.worklog.ticket.dto.TicketDeviceItem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.transaction.annotation.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机端免登录接口。
 *
 * <p>安全前提是「这里没有任何登录态」：
 * 1) 不读 UserContext；2) 渠道只由 form token 决定；3) 每个动作都有独立限流；
 * 4) 返回给报修人的视图一律走脱敏的 TicketPublicView。
 * 5) 单号可预测，必须校验该工单对应的浏览器授权或原查询密码，不能仅凭单号访问。
 */
@Validated
@RestController
@RequestMapping("/api/public/tickets")
public class PublicTicketController {

    private final TicketChannelService channelService;
    private final TicketFormTokenService formTokenService;
    private final TicketRateLimiter rateLimiter;
    private final TicketService ticketService;
    private final TicketDeviceAccess devices;
    private final OssPolicyService ossPolicyService;
    private final com.zjl.worklog.oss.OssObjectReader ossObjectReader;
    private final com.zjl.worklog.oss.OssDeleteService ossDeleteService;

    public PublicTicketController(TicketChannelService channelService,
                                  TicketFormTokenService formTokenService,
                                  TicketRateLimiter rateLimiter,
                                  TicketService ticketService,
                                  TicketDeviceAccess devices,
                                  OssPolicyService ossPolicyService,
                                  com.zjl.worklog.oss.OssObjectReader ossObjectReader,
                                  com.zjl.worklog.oss.OssDeleteService ossDeleteService) {
        this.channelService = channelService;
        this.formTokenService = formTokenService;
        this.rateLimiter = rateLimiter;
        this.ticketService = ticketService;
        this.devices = devices;
        this.ossPolicyService = ossPolicyService;
        this.ossObjectReader = ossObjectReader;
        this.ossDeleteService = ossDeleteService;
    }

    /** 第一步：扫码进来先换填表凭证（申请本身就受单 IP 限流约束） */
    @PostMapping("/form-token")
    public ApiResponse<Map<String, Object>> formToken(@Valid @RequestBody FormTokenRequest req,
                                                      HttpServletRequest request) {
        String ip = clientIp(request);
        if (!rateLimiter.acquire("token:ip:" + ip, 30, 60)) {
            throw new BizException(42901, "操作过于频繁，请稍后再试");
        }
        TicketChannelEntity channel = channelService.requireEnabled(req.getChannelCode());
        String token = formTokenService.issue(channel.getId(), ip);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("formToken", token);
        data.put("expiresInSeconds", formTokenService.ttlSeconds());
        data.put("channelName", channel.getChannelName());
        return ApiResponse.ok(data);
    }

    /** 表单配置：渠道名 + 可选问题类型 + 必填规则 */
    @GetMapping("/meta")
    public ApiResponse<TicketMetaView> meta(@RequestParam String formToken, HttpServletRequest request) {
        Long channelId = formTokenService.require(formToken, clientIp(request));
        return ApiResponse.ok(ticketService.meta(channelService.requireEnabledById(channelId)));
    }

    /** 图片直传签名：只允许图片、只有 5MB、目录锁死在本渠道 */
    @PostMapping("/upload-policy")
    public ApiResponse<Map<String, Object>> uploadPolicy(@Valid @RequestBody UploadPolicyRequest req,
                                                         HttpServletRequest request) {
        Long channelId = formTokenService.require(req.getFormToken(), clientIp(request));
        TicketChannelEntity channel = channelService.requireEnabledById(channelId);
        if (!rateLimiter.acquire("upload:ch:" + channelId, 120, 60)) {
            throw new BizException(42901, "上传过于频繁，请稍后再试");
        }
        String dir = TicketImageKeys.channelPrefix(ossDirPrefix(), channel.getChannelCode());
        return ApiResponse.ok(ossPolicyService.imagePolicy(dir, req.getFilename()));
    }

    /**
     * 报修人撤掉刚上传、还没提交的图。
     *
     * <p>没有登录态，保险三层：填表凭证绑渠道、key 必须落在本渠道目录、引用检查拦已入库的图。
     */
    @PostMapping("/delete-object")
    public ApiResponse<Boolean> deleteObject(@Valid @RequestBody DeleteObjectRequest req,
                                             HttpServletRequest request) {
        Long channelId = formTokenService.require(req.getFormToken(), clientIp(request));
        TicketChannelEntity channel = channelService.requireEnabledById(channelId);
        if (!rateLimiter.acquire("delete:ch:" + channelId, 60, 60)) {
            throw new BizException(42901, "操作过于频繁，请稍后再试");
        }
        String key = TicketImageKeys.toKey(req.getKey());
        if (key.isEmpty() || !TicketImageKeys.belongsToChannel(ossDirPrefix(), channel.getChannelCode(), key)) {
            throw new BizException(40303, "图片不属于当前登记入口");
        }
        ossDeleteService.deleteUnreferenced(key, "visitor:" + channel.getChannelCode());
        return ApiResponse.ok(true);
    }

    /** 提交问题。"" 与 "/" 都要认：旧前端 axios.post('/') 会带尾斜杠，Boot 3 默认不匹配。 */
    @Transactional(rollbackFor = Exception.class)
    @PostMapping({"", "/"})
    public ApiResponse<Map<String, Object>> submit(@Valid @RequestBody PublicSubmitRequest req,
                                                   HttpServletRequest request, HttpServletResponse response) {
        TicketService.SubmitResult result = ticketService.submit(req, clientIp(request), request.getHeader("User-Agent"));
        if (!result.isFake() && TicketDeviceAccess.MODE.equals(request.getHeader("X-Ticket-Auth"))) {
            devices.bind(result.getTicketNo(), request, response);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ticketNo", result.getTicketNo());
        // 查询密码只在这一次响应里回显，库里存的是它的 SHA-256；忘了只能找科室按单号查
        data.put("queryCode", result.getQueryCode());
        // accessToken 是历史字段名，值与 queryCode 相同：浏览器里可能还缓存着没更新的旧前端，只认这个键
        data.put("accessToken", result.getQueryCode());
        data.put("saved", !result.isFake());
        return ApiResponse.ok(data);
    }

    @GetMapping("/mine")
    public ApiResponse<List<TicketDeviceItem>> mine(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return ApiResponse.ok(devices.list(request));
    }

    /** 旧会话迁移和换机恢复只能用原查询密码授权，不能用设备模式代替密码。 */
    @PostMapping("/{ticketNo}/remember")
    public ApiResponse<Boolean> remember(@PathVariable String ticketNo,
                                         @RequestHeader("X-Ticket-Auth") String auth,
                                         HttpServletRequest request, HttpServletResponse response) {
        if (TicketDeviceAccess.MODE.equals(auth)) {
            throw new BizException(40301, "请使用原工单的查询凭证");
        }
        ServiceTicketEntity ticket = ticketService.requireVisitorAccess(ticketNo, auth, clientIp(request));
        devices.bind(ticket.getTicketNo(), request, response);
        return ApiResponse.ok(true);
    }

    @PostMapping("/{ticketNo}/forget")
    public ApiResponse<Boolean> forget(@PathVariable String ticketNo, HttpServletRequest request) {
        devices.forget(ticketNo, request);
        return ApiResponse.ok(true);
    }

    private ServiceTicketEntity requireTicket(String ticketNo, String auth, HttpServletRequest request) {
        if (TicketDeviceAccess.MODE.equals(auth)) {
            return devices.require(ticketNo, request);
        }
        return ticketService.requireVisitorAccess(ticketNo, auth, clientIp(request));
    }

    /** 设备授权或旧版单号及密码查进度。 */
    @GetMapping("/{ticketNo}")
    public ApiResponse<TicketPublicView> detail(@PathVariable String ticketNo,
                                                @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                                HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        return ApiResponse.ok(ticketService.publicDetail(ticket));
    }

    /** 报修人补充说明 */
    @PostMapping("/{ticketNo}/reply")
    public ApiResponse<Boolean> reply(@PathVariable String ticketNo,
                                      @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                      @Valid @RequestBody ReporterReplyRequest req,
                                      HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        ticketService.reporterReply(ticket, req.getRemark(), req.getImageKeys());
        return ApiResponse.ok(true);
    }

    /** 报修人确认已解决 */
    @PostMapping("/{ticketNo}/confirm")
    public ApiResponse<Boolean> confirm(@PathVariable String ticketNo,
                                       @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                       HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        ticketService.reporterConfirm(ticket);
        return ApiResponse.ok(true);
    }

    /** 报修人退回（24 小时内） */
    @PostMapping("/{ticketNo}/reopen")
    public ApiResponse<Boolean> reopen(@PathVariable String ticketNo,
                                       @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                       @Valid @RequestBody ReporterReopenRequest req,
                                       HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        ticketService.reporterReopen(ticket, req.getReason());
        return ApiResponse.ok(true);
    }

    /** 报修人评价 */
    @PostMapping("/{ticketNo}/rate")
    public ApiResponse<Boolean> rate(@PathVariable String ticketNo,
                                     @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                     @Valid @RequestBody ReporterRateRequest req,
                                     HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        ticketService.reporterRate(ticket, req.getRating(), req.getComment());
        return ApiResponse.ok(true);
    }

    /**
     * 图片代理：先认查询密码，再把 OSS 对象吐出去。
     * 只允许读取该工单自己登记的 key，避免拿别人的单号读别人的附件。
     */
    @GetMapping("/{ticketNo}/image")
    public ResponseEntity<byte[]> image(@PathVariable String ticketNo,
                                       @RequestParam String key,
                                       @RequestHeader(value = "X-Ticket-Auth", required = false) String auth,
                                       HttpServletRequest request) {
        ServiceTicketEntity ticket = requireTicket(ticketNo, auth, request);
        if (ticketService.findImage(ticket, key) == null) {
            throw new BizException(40303, "图片不属于该工单");
        }
        byte[] data = ossObjectReader.read(key);
        MediaType type = key.toLowerCase().endsWith(".png") ? MediaType.IMAGE_PNG
                : key.toLowerCase().endsWith(".gif") ? MediaType.IMAGE_GIF
                : key.toLowerCase().endsWith(".webp") ? MediaType.parseMediaType("image/webp")
                : MediaType.IMAGE_JPEG;
        return ResponseEntity.ok()
                .contentType(type)
                .header("Cache-Control", "private, no-store")
                .body(data);
    }

    /** dir-prefix 兜底值：真正生效的值每次现读「参数配置 → OSS 存储」，yml 只在缺项时顶上 */
    @org.springframework.beans.factory.annotation.Value("${aliyun.oss.dir-prefix:}")
    private String ossDirPrefixValue;

    @org.springframework.beans.factory.annotation.Autowired
    private com.zjl.worklog.config.SysConfigService sysConfigService;

    private String ossDirPrefix() {
        return sysConfigService.getString(com.zjl.worklog.oss.OssRuntimeConfig.GROUP_OSS,
                com.zjl.worklog.oss.OssRuntimeConfig.KEY_DIR_PREFIX, ossDirPrefixValue);
    }

    /**
     * 取真实来访 IP。
     * application.yml 里开了 server.forward-headers-strategy=framework，
     * Spring 已经解析过 X-Forwarded-For，所以直接 getRemoteAddr 即可，不要再手工取头部。
     */
    private static String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null ? "unknown" : ip;
    }

    public static class FormTokenRequest {
        @NotBlank(message = "缺少渠道信息，请重新扫码")
        @Size(max = 64)
        private String channelCode;

        public String getChannelCode() {
            return channelCode;
        }

        public void setChannelCode(String channelCode) {
            this.channelCode = channelCode;
        }
    }

    public static class DeleteObjectRequest {
        @NotBlank
        @Size(max = 64)
        private String formToken;
        @NotBlank(message = "缺少图片")
        @Size(max = 512)
        private String key;

        public String getFormToken() {
            return formToken;
        }

        public void setFormToken(String formToken) {
            this.formToken = formToken;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }
    }

    public static class UploadPolicyRequest {
        @NotBlank
        @Size(max = 64)
        private String formToken;
        @Size(max = 255)
        private String filename;

        public String getFormToken() {
            return formToken;
        }

        public void setFormToken(String formToken) {
            this.formToken = formToken;
        }

        public String getFilename() {
            return filename;
        }

        public void setFilename(String filename) {
            this.filename = filename;
        }
    }

    public static class ReporterReplyRequest {
        @NotBlank(message = "请填写补充内容")
        @Size(max = 2000, message = "补充内容不超过 2000 字")
        private String remark;
        @Size(max = 9)
        private List<String> imageKeys;

        public String getRemark() {
            return remark;
        }

        public void setRemark(String remark) {
            this.remark = remark;
        }

        public List<String> getImageKeys() {
            return imageKeys;
        }

        public void setImageKeys(List<String> imageKeys) {
            this.imageKeys = imageKeys;
        }
    }

    public static class ReporterReopenRequest {
        @Size(max = 500)
        private String reason;

        public String getReason() {
            return reason;
        }

        public void setReason(String reason) {
            this.reason = reason;
        }
    }

    public static class ReporterRateRequest {
        private Integer rating;
        @Size(max = 255)
        private String comment;

        public Integer getRating() {
            return rating;
        }

        public void setRating(Integer rating) {
            this.rating = rating;
        }

        public String getComment() {
            return comment;
        }

        public void setComment(String comment) {
            this.comment = comment;
        }
    }
}
