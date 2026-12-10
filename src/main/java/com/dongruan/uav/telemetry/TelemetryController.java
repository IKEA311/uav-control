package com.dongruan.uav.telemetry;

import com.dongruan.uav.audit.AuditLog;
import com.dongruan.uav.audit.AuditService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.common.R;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/telemetry")
public class TelemetryController {

    private final TelemetryService service;
    private final AuditService audit;

    public TelemetryController(TelemetryService service, AuditService audit) {
        this.service = service;
        this.audit = audit;
    }

    /**
     * 历史轨迹回放数据。minutes 表示回溯多少分钟。
     */
    @GetMapping("/history")
    public R<List<Map<String, Object>>> history(@RequestParam String deviceId,
                                                @RequestParam(defaultValue = "10") int minutes,
                                                @RequestParam(defaultValue = "1200") int limit) {
        long to = System.currentTimeMillis();
        long from = to - Math.max(1, minutes) * 60_000L;
        long t0 = System.currentTimeMillis();
        String operator = currentUser();
        try {
            List<Map<String, Object>> data = service.history(deviceId, from, to, limit);
            // 回放要解密历史密文，属于解密授权，必须留痕
            audit.record(AuditLog.DECRYPT, "历史轨迹解密", operator, deviceId,
                    "回溯 " + minutes + " 分钟，解密 " + data.size() + " 条",
                    null, AuditLog.SUCCESS, System.currentTimeMillis() - t0);
            return R.ok(data);
        } catch (RuntimeException e) {
            audit.record(AuditLog.DECRYPT, "历史轨迹解密", operator, deviceId,
                    "失败：" + e.getMessage(), null, AuditLog.FAIL,
                    System.currentTimeMillis() - t0);
            throw e;
        }
    }

    private String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "anonymous" : String.valueOf(a.getPrincipal());
    }

    @PostMapping(value = "/ingest", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public R<Map<String, Object>> ingest(
            @RequestHeader("X-Device-Id") String deviceId,
            @RequestHeader(value = "X-Key-Version", defaultValue = "1") int keyVersion,
            @RequestBody byte[] body) {
        return R.ok(service.ingest(deviceId, keyVersion, body));
    }

    /**
     * 多包聚合上报：packets 是若干条 base64 报文，各自独立校验，
     * 结果按条回报，一条失败不影响同批其他报文。
     */
    @PostMapping(value = "/ingest-batch", consumes = MediaType.APPLICATION_JSON_VALUE)
    public R<Map<String, Object>> ingestBatch(@RequestBody BatchReq req) {
        if (req.deviceId() == null || req.deviceId().isBlank()) {
            throw new BizException(4002, "缺少 deviceId");
        }
        List<byte[]> packets = new ArrayList<>();
        for (String b64 : req.packets() == null ? List.<String>of() : req.packets()) {
            try {
                packets.add(Base64.getDecoder().decode(b64));
            } catch (IllegalArgumentException e) {
                throw new BizException(4002, "报文不是合法 base64");
            }
        }
        return R.ok(service.ingestBatch(req.deviceId(),
                req.keyVersion() == null ? 1 : req.keyVersion(), packets));
    }

    public record BatchReq(String deviceId, Integer keyVersion, List<String> packets) {
    }
}
