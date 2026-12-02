package com.dongruan.uav.telemetry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版防重放。单机有效，重启即丢——演示与单实例部署够用。
 */
@Component
@ConditionalOnProperty(name = "uav.replay.backend", havingValue = "memory", matchIfMissing = true)
public class InMemoryReplayStore implements ReplayStore {

    private final long timeWindowMs;
    private final int seqWindow;
    private final Map<String, DeviceWindow> windows = new ConcurrentHashMap<>();

    public InMemoryReplayStore(@Value("${uav.replay.time-window-ms:30000}") long timeWindowMs,
                               @Value("${uav.replay.seq-window:128}") int seqWindow) {
        this.timeWindowMs = timeWindowMs;
        this.seqWindow = seqWindow;
    }

    private static final class DeviceWindow {
        long maxSeq = Long.MIN_VALUE;
        final Deque<Long> recent = new ArrayDeque<>();
    }

    @Override
    public String check(String deviceId, long seq, long ts) {
        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) > timeWindowMs) {
            return "时间戳超出允许窗口（±" + timeWindowMs / 1000 + "s）";
        }
        DeviceWindow w = windows.computeIfAbsent(deviceId, k -> new DeviceWindow());
        synchronized (w) {
            if (w.recent.contains(seq)) {
                return "重放报文：序列号 " + seq + " 已处理过";
            }
            if (w.maxSeq != Long.MIN_VALUE && seq <= w.maxSeq - seqWindow) {
                return "序列号 " + seq + " 超出滑动窗口";
            }
            w.recent.addLast(seq);
            if (w.recent.size() > seqWindow * 2L) {
                w.recent.removeFirst();
            }
            w.maxSeq = Math.max(w.maxSeq, seq);
        }
        return null;
    }

    @Override
    public String backend() {
        return "memory";
    }
}
