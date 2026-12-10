package com.dongruan.uav.alert;

import com.dongruan.uav.audit.Audited;
import com.dongruan.uav.common.R;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 权限统一由 {@code SecurityConfig} 按路径判定，这里不再挂方法级注解——
 * 两处都写会让「告警规则启停」这类接口的准入条件分散，改一处忘一处。
 */
@RestController
@RequestMapping("/api/alerts")
public class AlertController {

    private final AlertService service;

    public AlertController(AlertService service) {
        this.service = service;
    }

    public record HandleReq(String comment) {
    }

    @GetMapping
    public R<List<AlertRecord>> list(@RequestParam(required = false) String status,
                                     @RequestParam(required = false) String level,
                                     @RequestParam(defaultValue = "100") int limit) {
        return R.ok(service.list(status, level, limit));
    }

    @GetMapping("/stats")
    public R<Map<String, Object>> stats() {
        return R.ok(service.stats());
    }

    @GetMapping("/rules")
    public R<List<Map<String, Object>>> rules() {
        return R.ok(service.rules());
    }

    public record PublishReq(String applyTo, String conditionExpr, String remark,
                             LocalDateTime effectiveFrom) {
    }

    /**
     * 发布规则新版本：法规或运行参数变了只改配置，不改代码。
     * 条件形如 {@code batt < 10 => CRITICAL:RTL; batt < 20 => MAJOR:NOTIFY}。
     */
    @Audited(action = "发布告警规则版本")
    @PostMapping("/rules/{code}/versions")
    public R<AlertRuleVersion> publish(@PathVariable String code, @RequestBody PublishReq req) {
        return R.ok(service.publishRule(code, req.applyTo(), req.conditionExpr(),
                req.remark(), req.effectiveFrom()));
    }

    @Audited(action = "确认告警")
    @PostMapping("/{id}/ack")
    public R<AlertRecord> ack(@PathVariable long id, Authentication auth,
                              @RequestBody(required = false) HandleReq req) {
        return R.ok(service.ack(id, auth.getName(), req == null ? "已确认" : req.comment()));
    }

    @Audited(action = "归档告警")
    @PostMapping("/{id}/close")
    public R<AlertRecord> close(@PathVariable long id, Authentication auth,
                                @RequestBody(required = false) HandleReq req) {
        return R.ok(service.close(id, auth.getName(), req == null ? "处置完毕" : req.comment()));
    }

    @Audited(action = "启停告警规则")
    @PostMapping("/rules/{code}/toggle")
    public R<Void> toggle(@PathVariable String code, @RequestParam boolean enabled) {
        service.toggleRule(code, enabled);
        return R.ok();
    }
}
