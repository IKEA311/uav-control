package com.dongruan.uav.telemetry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Nonce 复用检测。防重放挡不住的场景在这里验证：
 * 序号、时间戳都不同，只有 Nonce 相同。
 */
class InMemoryNonceStoreTest {

    private static byte[] nonce(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[12];
        System.arraycopy(b, 0, out, 0, Math.min(b.length, 12));
        return out;
    }

    @Test
    @DisplayName("首次使用的 Nonce 应通过")
    void firstUsePasses() {
        InMemoryNonceStore store = new InMemoryNonceStore(64);
        assertNull(store.check("UAV-0001", nonce("nonce-a")));
    }

    @Test
    @DisplayName("同一设备复用同一 Nonce 应被拒")
    void reuseRejected() {
        InMemoryNonceStore store = new InMemoryNonceStore(64);
        assertNull(store.check("UAV-0001", nonce("nonce-a")));
        String reason = store.check("UAV-0001", nonce("nonce-a"));
        assertNotNull(reason);
        assertTrue(reason.startsWith("Nonce 复用"), reason);
    }

    @Test
    @DisplayName("不同设备的 Nonce 互不影响")
    void perDeviceIsolation() {
        InMemoryNonceStore store = new InMemoryNonceStore(64);
        assertNull(store.check("UAV-0001", nonce("nonce-a")));
        assertNull(store.check("UAV-0002", nonce("nonce-a")));
    }

    @Test
    @DisplayName("超出容量后最早登记的 Nonce 被淘汰")
    void evictionIsFifo() {
        InMemoryNonceStore store = new InMemoryNonceStore(16);
        assertNull(store.check("UAV-0001", nonce("nonce-0001")));
        for (int i = 2; i <= 16; i++) {
            assertNull(store.check("UAV-0001", nonce("nonce-" + i)));
        }
        // 容量 16，第 17 个进来时最早的那个被淘汰，因此它可以再次使用
        assertNull(store.check("UAV-0001", nonce("nonce-0017")));
        assertNull(store.check("UAV-0001", nonce("nonce-0001")));
        // 最近使用的仍然被拒
        assertNotNull(store.check("UAV-0001", nonce("nonce-0017")));
    }

    @Test
    @DisplayName("后端名称为 memory")
    void backendName() {
        assertEquals("memory", new InMemoryNonceStore(64).backend());
    }
}
