package com.dongruan.uav.telemetry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Redis 版防重放。多实例共享同一份窗口，重启不丢。
 *
 * <p>用到的结构很简单，都是 SET/GET 级别，不需要 Lua：
 * <ul>
 *   <li>{@code uav:replay:{deviceId}:{seq}} —— SET NX PX 做去重，TTL 与时间窗对齐</li>
 *   <li>{@code uav:replay:max:{deviceId}} —— 记录该设备见过的最大序列号，用于窗口下界判断</li>
 * </ul>
 *
 * <p>已知取舍：窗口下界的「读-比较-写」不是原子的，同一设备两个并发报文可能同时通过下界检查。
 * 但精确重放仍被 SETNX 挡住（同一 seq 只能成功一次），所以最坏情况只是多放过一条"旧但没重复"的报文，
 * 不会导致重放被接受。要做到严格原子需要 Lua 脚本或 Redis 事务，这里按演示与单写者场景取舍。
 */
@Component
@ConditionalOnProperty(name = "uav.replay.backend", havingValue = "redis")
public class RedisReplayStore implements ReplayStore {

    private static final String DEDUPE_PREFIX = "uav:replay:";
    private static final String MAX_PREFIX = "uav:replay:max:";

    private final StringRedisTemplate redis;
    private final long timeWindowMs;
    private final int seqWindow;

    public RedisReplayStore(StringRedisTemplate redis,
                            @Value("${uav.replay.time-window-ms:30000}") long timeWindowMs,
                            @Value("${uav.replay.seq-window:128}") int seqWindow) {
        this.redis = redis;
        this.timeWindowMs = timeWindowMs;
        this.seqWindow = seqWindow;
    }

    @Override
    public String check(String deviceId, long seq, long ts) {
        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) > timeWindowMs) {
            return "时间戳超出允许窗口（±" + timeWindowMs / 1000 + "s）";
        }

        Duration ttl = Duration.ofMillis(timeWindowMs);
        String maxKey = MAX_PREFIX + deviceId;

        // 先看窗口下界，再登记去重键，避免"拒绝了却把序号标成已处理"
        String maxStr = redis.opsForValue().get(maxKey);
        if (maxStr != null) {
            try {
                long max = Long.parseLong(maxStr);
                if (seq <= max - seqWindow) {
                    return "序列号 " + seq + " 超出滑动窗口";
                }
            } catch (NumberFormatException ignored) {
                // 脏数据当作没有窗口，重新建立
            }
        }

        Boolean fresh = redis.opsForValue()
                .setIfAbsent(DEDUPE_PREFIX + deviceId + ":" + seq, "1", ttl);
        if (Boolean.FALSE.equals(fresh)) {
            return "重放报文：序列号 " + seq + " 已处理过";
        }

        // 推进最大序号；无论是否推进都续一次 TTL，保证活跃设备的窗口不中途过期
        boolean advanced = maxStr == null || seq > parseOrMin(maxStr);
        if (advanced) {
            redis.opsForValue().set(maxKey, String.valueOf(seq), ttl);
        } else {
            redis.expire(maxKey, ttl);
        }
        return null;
    }

    private long parseOrMin(String v) {
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    @Override
    public String backend() {
        return "redis";
    }
}
