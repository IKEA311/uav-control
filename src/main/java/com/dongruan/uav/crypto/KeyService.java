package com.dongruan.uav.crypto;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * 密钥派生。
 * 设备主密钥 = HKDF(根密钥, salt=deviceId, info="uav-master-v{version}")
 * 会话密钥   = HKDF(设备主密钥, salt=deviceId, info="uav-session-v1")
 * 轮换时版本号 +1，设备主密钥与会话密钥随之变化，历史数据按密文头里的版本解密。
 */
@Service
public class KeyService {

    private final CryptoProperties props;

    public KeyService(CryptoProperties props) {
        this.props = props;
    }

    public byte[] deviceMaster(String deviceId, int version) {
        try {
            return Hkdf.derive(props.rootKeyBytes(),
                    deviceId.getBytes(StandardCharsets.UTF_8),
                    ("uav-master-v" + version).getBytes(StandardCharsets.UTF_8), 32);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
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
        try {
            return Hkdf.derive(props.rootKeyBytes(),
                    "uav-field".getBytes(StandardCharsets.UTF_8),
                    "aes-gcm-field".getBytes(StandardCharsets.UTF_8), 32);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
