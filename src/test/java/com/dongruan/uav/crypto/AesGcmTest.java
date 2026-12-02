package com.dongruan.uav.crypto;

import com.dongruan.uav.common.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AES-256-GCM 正确性与完整性。标准向量取自 NIST GCM 规范 Test Case 13。
 */
class AesGcmTest {

    private static final HexFormat HEX = HexFormat.of();

    @Test
    @DisplayName("NIST GCM Test Case 13：全零密钥、空明文，输出应等于标准 Tag")
    void nistTestCase13() {
        byte[] key = new byte[32];
        byte[] nonce = new byte[12];
        byte[] out = AesGcm.encrypt(key, nonce, null, new byte[0]);

        assertEquals("530f8afbc74536b9a963b4f1c4cb738b", HEX.formatHex(out),
                "AES-256-GCM 输出与 NIST 标准向量不一致");
    }

    @Test
    @DisplayName("加解密往返一致")
    void roundTrip() {
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        byte[] nonce = "nonce-12byte".getBytes(StandardCharsets.UTF_8);
        byte[] aad = "UAV-0001|42".getBytes(StandardCharsets.UTF_8);
        byte[] plain = "{\"lat\":30.75,\"lng\":103.93}".getBytes(StandardCharsets.UTF_8);

        byte[] ct = AesGcm.encrypt(key, nonce, aad, plain);
        assertNotEquals(HEX.formatHex(plain), HEX.formatHex(ct), "密文不应等于明文");

        byte[] back = AesGcm.decrypt(key, nonce, aad, ct);
        assertArrayEquals(plain, back);
    }

    @Test
    @DisplayName("密文被改一个字节，认证标签校验必须失败")
    void tamperedCipherTextRejected() {
        byte[] key = new byte[32];
        byte[] nonce = new byte[12];
        byte[] ct = AesGcm.encrypt(key, nonce, null, "hello uav".getBytes(StandardCharsets.UTF_8));

        byte[] bad = Arrays.copyOf(ct, ct.length);
        bad[bad.length - 1] ^= 0xFF;

        BizException e = assertThrows(BizException.class, () -> AesGcm.decrypt(key, nonce, null, bad));
        assertEquals(4010, e.getCode());
    }

    @Test
    @DisplayName("AAD 不一致时解密必须失败")
    void wrongAadRejected() {
        byte[] key = new byte[32];
        byte[] nonce = new byte[12];
        byte[] aad = "UAV-0001|1".getBytes(StandardCharsets.UTF_8);
        byte[] ct = AesGcm.encrypt(key, nonce, aad, "payload".getBytes(StandardCharsets.UTF_8));

        byte[] otherAad = "UAV-0002|1".getBytes(StandardCharsets.UTF_8);
        BizException e = assertThrows(BizException.class,
                () -> AesGcm.decrypt(key, nonce, otherAad, ct));
        assertEquals(4010, e.getCode());
    }

    @Test
    @DisplayName("密钥不匹配时解密必须失败")
    void wrongKeyRejected() {
        byte[] key = new byte[32];
        byte[] nonce = new byte[12];
        byte[] ct = AesGcm.encrypt(key, nonce, null, "payload".getBytes(StandardCharsets.UTF_8));

        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        assertThrows(BizException.class, () -> AesGcm.decrypt(otherKey, nonce, null, ct));
    }
}
