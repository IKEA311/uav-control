package com.dongruan.uav.telemetry;

import com.dongruan.uav.common.BizException;
import org.springframework.stereotype.Component;

/**
 * Nonce 复用检测入口，具体存储交给 {@link NonceStore}，内存与 Redis 两套实现按配置切换。
 *
 * <p>错误码：4017 Nonce 复用。
 *
 * <p>登记时机放在防重放之后、解密之前：先让重放报文在更便宜的检查上被拒，
 * 再登记 Nonce。登记不依赖解密是否成功——解密失败的报文同样消耗了一个 Nonce，
 * 放它过去等于给攻击者留了重试同一个 Nonce 的机会。
 */
@Component
public class NonceGuard {

    private final NonceStore store;

    public NonceGuard(NonceStore store) {
        this.store = store;
    }

    public void check(String deviceId, byte[] nonce) {
        String reason = store.check(deviceId, nonce);
        if (reason != null) {
            throw new BizException(4017, reason);
        }
    }

    /** 当前使用的后端，供状态接口展示。 */
    public String backend() {
        return store.backend();
    }
}
