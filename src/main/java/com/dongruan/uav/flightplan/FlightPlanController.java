package com.dongruan.uav.flightplan;

import com.dongruan.uav.audit.Audited;
import com.dongruan.uav.common.R;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/plans")
public class FlightPlanController {

    private final FlightPlanService service;

    public FlightPlanController(FlightPlanService service) {
        this.service = service;
    }

    private String who(Authentication auth) {
        return auth == null ? "anonymous" : auth.getName();
    }

    public record CommentReq(String comment) {
    }

    @GetMapping
    public R<List<FlightPlan>> list(@RequestParam(required = false) String status) {
        return R.ok(service.list(status));
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable long id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plan", service.get(id));
        m.put("approvals", service.approvals(id));
        return R.ok(m);
    }

    @Audited(action = "新建飞行计划")
    @PostMapping
    public R<FlightPlan> create(@RequestBody FlightPlan plan, Authentication auth) {
        return R.ok(service.create(plan, who(auth)));
    }

    /**
     * 预检：不落库，只跑校验，方便前端在提交前提示。
     */
    @PostMapping("/validate")
    public R<CheckResult> validate(@RequestBody FlightPlan plan) {
        return R.ok(service.validate(plan));
    }

    @Audited(action = "提交飞行计划")
    @PostMapping("/{id}/submit")
    public R<FlightPlan> submit(@PathVariable long id, Authentication auth) {
        return R.ok(service.submit(id, who(auth)));
    }

    @Audited(action = "部门审核")
    @PostMapping("/{id}/dept-approve")
    public R<FlightPlan> deptApprove(@PathVariable long id, Authentication auth,
                                     @RequestBody(required = false) CommentReq req) {
        return R.ok(service.deptApprove(id, who(auth), req == null ? "部门审核通过" : req.comment()));
    }

    @Audited(action = "管制放行")
    @PostMapping("/{id}/control-approve")
    public R<FlightPlan> controlApprove(@PathVariable long id, Authentication auth,
                                        @RequestBody(required = false) CommentReq req) {
        return R.ok(service.controlApprove(id, who(auth),
                req == null ? "管制放行" : req.comment()));
    }

    @Audited(action = "驳回计划")
    @PostMapping("/{id}/reject")
    public R<FlightPlan> reject(@PathVariable long id, Authentication auth,
                                @RequestBody CommentReq req) {
        return R.ok(service.reject(id, who(auth), req == null ? null : "DEPT",
                req == null ? "驳回" : req.comment()));
    }
}
