package com.dongruan.uav.telemetry;

import com.dongruan.uav.common.BizException;
import org.springframework.stereotype.Component;

/**
 * 防重放入口。具体存储交给 {@link ReplayStore}，内存与 Redis 两套实现按配置切换。
 *
 * <p>错误码：4012 时间窗越界，4013 重放，4016 序列号超出滑动窗口。
 */
@Component
public class ReplayGuard {

    private final ReplayStore store;

    public ReplayGuard(ReplayStore store) {
        this.store = store;
    }

    public void check(String deviceId, long seq, long ts) {
        String reason = store.check(deviceId, seq, ts);
        if (reason == null) {
            return;
        }
        int code = reason.startsWith("时间戳") ? 4012
                : reason.startsWith("重放") ? 4013 : 4016;
        throw new BizException(code, reason);
    }

    /** 当前使用的后端，供状态接口展示。 */
    public String backend() {
        return store.backend();
    }
}
