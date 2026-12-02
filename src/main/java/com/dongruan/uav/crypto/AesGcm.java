package com.dongruan.uav.crypto;

import com.dongruan.uav.common.BizException;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM 认证加密。一次运算同时产出密文与 128 位认证标签。
 */
public final class AesGcm {

    private static final String TRANSFORM = "AES/GCM/NoPadding";

    private AesGcm() {
    }

    public static byte[] encrypt(byte[] key, byte[] nonce, byte[] aad, byte[] plain) {
        try {
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            if (aad != null && aad.length > 0) {
                c.updateAAD(aad);
            }
            return c.doFinal(plain);
        } catch (Exception e) {
            throw new BizException(5001, "加密失败：" + e.getMessage());
        }
    }

    public static byte[] decrypt(byte[] key, byte[] nonce, byte[] aad, byte[] cipherText) {
        try {
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            if (aad != null && aad.length > 0) {
                c.updateAAD(aad);
            }
            return c.doFinal(cipherText);
        } catch (AEADBadTagException e) {
            throw new BizException(4010, "认证标签校验失败：报文被篡改或密钥不匹配");
        } catch (Exception e) {
            throw new BizException(4011, "解密失败：" + e.getMessage());
        }
    }
}
