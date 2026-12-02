package com.dongruan.uav.telemetry;

/**
 * 防重放存储后端。通过返回 null，拒绝返回原因。
 *
 * <p>两种实现：内存版适合单机演示，Redis 版让多实例部署共享同一份重放窗口。
 * 用 {@code uav.replay.backend} 切换，业务代码不感知。
 */
public interface ReplayStore {

    /**
     * 校验一条报文是否可以接受。
     *
     * @return null 表示通过；非 null 是拒绝原因
     */
    String check(String deviceId, long seq, long ts);

    /** 后端名称，用于状态展示。 */
    String backend();
}
