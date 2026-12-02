package com.dongruan.uav.crypto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HKDF-SHA256，标准向量取自 RFC 5869 Appendix A.1。
 */
class HkdfTest {

    private static final HexFormat HEX = HexFormat.of();

    @Test
    @DisplayName("RFC 5869 Test Case 1：OKM 应与标准输出一致")
    void rfc5869Case1() throws Exception {
        byte[] ikm = repeat((byte) 0x0b, 22);
        byte[] salt = HEX.parseHex("000102030405060708090a0b0c");
        byte[] info = HEX.parseHex("f0f1f2f3f4f5f6f7f8f9");

        byte[] okm = Hkdf.derive(ikm, salt, info, 42);

        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf"
                        + "34007208d5b887185865",
                HEX.formatHex(okm), "HKDF 输出与 RFC 5869 标准向量不一致");
    }

    @Test
    @DisplayName("Extract 阶段的 PRK 应与标准一致")
    void rfc5869Case1Extract() throws Exception {
        byte[] ikm = repeat((byte) 0x0b, 22);
        byte[] salt = HEX.parseHex("000102030405060708090a0b0c");
        byte[] prk = Hkdf.extract(salt, ikm);
        assertEquals("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5",
                HEX.formatHex(prk));
    }

    @Test
    @DisplayName("不同 salt 派生出不同密钥")
    void differentSaltGivesDifferentKey() throws Exception {
        byte[] ikm = repeat((byte) 1, 32);
        byte[] a = Hkdf.derive(ikm, "dev-A".getBytes(), "session".getBytes(), 32);
        byte[] b = Hkdf.derive(ikm, "dev-B".getBytes(), "session".getBytes(), 32);
        assertFalse(java.util.Arrays.equals(a, b));
        assertEquals(32, a.length);
    }

    @Test
    @DisplayName("输出长度超过 32 字节时走多轮 expand，长度正确且可重复")
    void longOutputIsStable() throws Exception {
        byte[] ikm = repeat((byte) 7, 32);
        byte[] one = Hkdf.derive(ikm, null, null, 64);
        byte[] two = Hkdf.derive(ikm, null, null, 64);
        assertEquals(64, one.length);
        assertArrayEquals(one, two);
    }

    private static byte[] repeat(byte b, int n) {
        byte[] out = new byte[n];
        java.util.Arrays.fill(out, b);
        return out;
    }
}
