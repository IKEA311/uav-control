package com.dongruan.uav.telemetry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版 Nonce 复用检测。每台设备保留最近 N 个 Nonce，超出后按先进先出淘汰。
 *
 * <p>窗口大小按「时间窗内最多可能到达的报文数」取：1 Hz 上报、30 秒时间窗，
 * 正常设备只有 30 条左右，留到 1024 是给多包聚合与重传留余量。
 * 单机有效，重启即丢，与内存版防重放同档。
 */
@Component
@ConditionalOnProperty(name = "uav.replay.backend", havingValue = "memory", matchIfMissing = true)
public class InMemoryNonceStore implements NonceStore {

    private final int capacity;
    private final Map<String, LinkedHashSet<String>> seen = new ConcurrentHashMap<>();

    public InMemoryNonceStore(@Value("${uav.replay.nonce-window:1024}") int capacity) {
        this.capacity = Math.max(16, capacity);
    }

    @Override
    public String check(String deviceId, byte[] nonce) {
        String key = NonceStore.hex(nonce);
        LinkedHashSet<String> set = seen.computeIfAbsent(deviceId, k -> new LinkedHashSet<>());
        synchronized (set) {
            if (set.contains(key)) {
                return "Nonce 复用：同一密钥下 Nonce " + key + " 已使用过";
            }
            set.add(key);
            if (set.size() > capacity) {
                var it = set.iterator();
                it.next();
                it.remove();
            }
        }
        return null;
    }

    @Override
    public String backend() {
        return "memory";
    }
}
