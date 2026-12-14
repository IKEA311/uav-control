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
 *   <li>密文膨胀率：链路整包与落库 Base64 相对明文的比值</li>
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
    private final DistributionSummary plainBytes;
    private final DistributionSummary cipherBytes;
    private final DistributionSummary storedBytes;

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
        this.plainBytes = DistributionSummary.builder("uav.telemetry.plain.bytes")
                .description("遥测明文字节数")
                .baseUnit("bytes")
                .register(registry);
        this.cipherBytes = DistributionSummary.builder("uav.telemetry.cipher.bytes")
                .description("加密后整包字节数（含 28 字节报文头与 16 字节 GCM 认证标签）")
                .baseUnit("bytes")
                .register(registry);
        this.storedBytes = DistributionSummary.builder("uav.telemetry.stored.bytes")
                .description("落库 Base64 字符串长度")
                .baseUnit("bytes")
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
     * 密文膨胀率取样：明文字节数、链路上整包字节数、落库 Base64 长度。
     * 三者一起记，才能区分"算法开销"（前两者之差）与"存储编码开销"（后两者之差）。
     */
    public void recordSize(int plain, int cipher, int stored) {
        plainBytes.record(plain);
        cipherBytes.record(cipher);
        storedBytes.record(stored);
    }

    /**
     * 汇总成可直接抄进论文的表。时间单位统一毫秒，保留三位小数。
     */
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decrypt", timerStat(decryptTimer));
        m.put("commandEncrypt", timerStat(encryptTimer));
        m.put("e2e", summaryStat(e2eSummary));
        m.put("expansion", expansion());
        m.put("note", "接口响应时间见 /actuator/metrics/http.server.requests");
        return m;
    }

    /**
     * 密文膨胀率：链路整包 / 明文，落库 Base64 / 明文。
     * 固定开销是 28 字节报文头 + 16 字节认证标签，与明文长度无关，
     * 所以报文越短膨胀率越高，这个比值要连同样本数一起看。
     */
    private Map<String, Object> expansion() {
        long plain = (long) plainBytes.totalAmount();
        long cipher = (long) cipherBytes.totalAmount();
        long stored = (long) storedBytes.totalAmount();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", plainBytes.count());
        m.put("plainBytes", plain);
        m.put("cipherBytes", cipher);
        m.put("storedBytes", stored);
        m.put("wireRatio", plain == 0 ? 0 : round((double) cipher / plain));
        m.put("storedRatio", plain == 0 ? 0 : round((double) stored / plain));
        m.put("fixedOverheadBytes", 28 + 16);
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
        // Micrometer 的 max 与分位数走环形缓冲，默认约两分钟过期；count/mean/total 是累计值。
        // 指令下发是低频动作，窗口一过期分位数就全变 0，前端会把「窗口里没样本」显示成「0.00 ms」。
        // 计时器记录的是纳秒，窗口里有样本时 max 不可能为 0，据此把空窗口标出来。
        m.put("windowEmpty", snap.count() > 0 && snap.max(TimeUnit.NANOSECONDS) == 0);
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
        // 同上。端到端时延以毫秒记录，窗口内每一条都是 0 毫秒只可能是窗口已过期。
        m.put("windowEmpty", snap.count() > 0 && snap.max() == 0);
        return m;
    }

    private double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
