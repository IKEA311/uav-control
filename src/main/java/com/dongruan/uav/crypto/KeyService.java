package com.dongruan.uav.crypto;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * 密钥派生。
 * 设备主密钥 = KeyStore 条目 dev-{deviceId}-v{version}，缺失时按
 *              HKDF(根密钥, salt=deviceId, info="uav-master-v{version}") 派生后落库
 * 会话密钥   = HKDF(设备主密钥, salt=deviceId, info="uav-session-v1")
 * 轮换时版本号 +1，设备主密钥与会话密钥随之变化，历史数据按密文头里的版本解密。
 *
 * <p>密钥的持有者是 {@link KeyStoreService}，这里只做派生与会话密钥的即时计算，
 * 派生出的会话密钥不落盘。
 */
@Service
public class KeyService {

    private final KeyStoreService store;

    public KeyService(KeyStoreService store) {
        this.store = store;
    }

    public byte[] deviceMaster(String deviceId, int version) {
        return store.deviceMaster(deviceId, version);
    }

    public byte[] sessionKey(String deviceId, int version) {
        try {
            return Hkdf.derive(deviceMaster(deviceId, version),
                    deviceId.getBytes(StandardCharsets.UTF_8),
                    "uav-session-v1".getBytes(StandardCharsets.UTF_8), 32);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 字段级加密使用的数据密钥，与设备链路密钥隔离。
     */
    public byte[] fieldKey() {
        return store.fieldKey();
    }

    /**
     * 盲索引 HMAC 密钥。
     */
    public byte[] hmacKey() {
        return store.hmacKey();
    }
}
