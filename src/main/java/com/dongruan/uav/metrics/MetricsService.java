package com.dongruan.uav.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 性能指标。
 *
 * <p>三类核心指标，对应需求文档 NFR-03 / NFR-04：
 * <ul>
 *   <li>单条报文解密耗时（服务端）</li>
 *   <li>单条指令加密耗时（服务端）</li>
 *   <li>端到端时延：设备时间戳 → 服务端处理完成</li>
 * </ul>
 *
 * <p>另外接口响应时间由 Actuator 自带的 http.server.requests 统计，
 * 在 /actuator/metrics/http.server.requests 能看到。
 */
@Service
public class MetricsService {

    private final Timer decryptTimer;
    private final Timer encryptTimer;
    private final DistributionSummary e2eSummary;

    public MetricsService(MeterRegistry registry) {
        this.decryptTimer = Timer.builder("uav.telemetry.decrypt")
                .description("单条遥测报文解密耗时")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
        this.encryptTimer = Timer.builder("uav.command.encrypt")
                .description("单条指令加密耗时")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
        this.e2eSummary = DistributionSummary.builder("uav.telemetry.e2e")
                .description("设备时间戳到服务端处理完成的端到端时延")
                .baseUnit("milliseconds")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public void recordDecrypt(long nanos) {
        decryptTimer.record(nanos, TimeUnit.NANOSECONDS);
    }

    public void recordEncrypt(long nanos) {
        encryptTimer.record(nanos, TimeUnit.NANOSECONDS);
    }

    public void recordE2e(long millis) {
        if (millis >= 0 && millis < 3_600_000L) {
            e2eSummary.record(millis);
        }
    }

    /**
     * 汇总成可直接抄进论文的表。时间单位统一毫秒，保留三位小数。
     */
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decrypt", timerStat(decryptTimer));
        m.put("commandEncrypt", timerStat(encryptTimer));
        m.put("e2e", summaryStat(e2eSummary));
        m.put("note", "接口响应时间见 /actuator/metrics/http.server.requests");
        return m;
    }

    private Map<String, Object> timerStat(Timer t) {
        var snap = t.takeSnapshot();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", snap.count());
        m.put("meanMs", round(snap.mean(TimeUnit.MILLISECONDS)));
        m.put("maxMs", round(snap.max(TimeUnit.MILLISECONDS)));
        m.put("totalMs", round(snap.total(TimeUnit.MILLISECONDS)));
        for (ValueAtPercentile v : snap.percentileValues()) {
            m.put("p" + Math.round(v.percentile() * 100), round(v.value(TimeUnit.MILLISECONDS)));
        }
        return m;
    }

    private Map<String, Object> summaryStat(DistributionSummary s) {
        var snap = s.takeSnapshot();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", snap.count());
        m.put("meanMs", round(snap.mean()));
        m.put("maxMs", round(snap.max()));
        for (ValueAtPercentile v : snap.percentileValues()) {
            m.put("p" + Math.round(v.percentile() * 100), round(v.value()));
        }
        return m;
    }

    private double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
