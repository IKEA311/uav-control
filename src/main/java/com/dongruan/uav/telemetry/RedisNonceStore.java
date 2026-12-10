package com.dongruan.uav.telemetry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Redis 版 Nonce 复用检测。多实例共享，TTL 与防重放时间窗对齐。
 *
 * <p>键 {@code uav:nonce:{deviceId}:{hex}} 用 SET NX PX 登记，TTL 到期后自动清理，
 * 不需要额外淘汰逻辑——时间窗之外的报文本来就会被防重放挡掉。
 */
@Component
@ConditionalOnProperty(name = "uav.replay.backend", havingValue = "redis")
public class RedisNonceStore implements NonceStore {

    private static final String PREFIX = "uav:nonce:";

    private final StringRedisTemplate redis;
    private final long timeWindowMs;

    public RedisNonceStore(StringRedisTemplate redis,
                           @Value("${uav.replay.time-window-ms:30000}") long timeWindowMs) {
        this.redis = redis;
        this.timeWindowMs = timeWindowMs;
    }

    @Override
    public String check(String deviceId, byte[] nonce) {
        String key = NonceStore.hex(nonce);
        Boolean fresh = redis.opsForValue()
                .setIfAbsent(PREFIX + deviceId + ":" + key, "1", Duration.ofMillis(timeWindowMs));
        if (Boolean.FALSE.equals(fresh)) {
            return "Nonce 复用：同一密钥下 Nonce " + key + " 已使用过";
        }
        return null;
    }

    @Override
    public String backend() {
        return "redis";
    }
}
