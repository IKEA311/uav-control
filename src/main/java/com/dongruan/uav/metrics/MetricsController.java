package com.dongruan.uav.metrics;

import com.dongruan.uav.common.R;
import com.dongruan.uav.telemetry.NonceGuard;
import com.dongruan.uav.telemetry.ReplayGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 性能指标汇总接口。压测跑完后直接读这张表填论文。
 */
@RestController
@RequestMapping("/api/metrics")
public class MetricsController {

    private final MetricsService metrics;
    private final ReplayGuard replayGuard;
    private final NonceGuard nonceGuard;

    public MetricsController(MetricsService metrics, ReplayGuard replayGuard, NonceGuard nonceGuard) {
        this.metrics = metrics;
        this.replayGuard = replayGuard;
        this.nonceGuard = nonceGuard;
    }

    @GetMapping("/summary")
    public R<Map<String, Object>> summary() {
        Map<String, Object> m = new java.util.LinkedHashMap<>(metrics.summary());
        m.put("replayBackend", replayGuard.backend());
        m.put("nonceBackend", nonceGuard.backend());
        return R.ok(m);
    }
}
