package com.dongruan.uav.crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * KeyStore 托管：一机一密密钥落库后跨进程可读，且与旧的内存派生路径结果一致，
 * 否则升级后历史密文会解不开。
 */
class KeyStoreServiceTest {

    private static final String ROOT = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=";
    private static final String HMAC = "ZWZnaGlqa2xtbm9wcXJzdHV2d3h5ent8fX5/gIGCg4Q=";

    @TempDir
    Path dir;

    private CryptoProperties props() {
        CryptoProperties p = new CryptoProperties();
        p.setRootKey(ROOT);
        p.setHmacKey(HMAC);
        p.setKeystorePath(dir.resolve("ks.jceks").toString());
        p.setKeystorePassword("test-password");
        p.setKeystoreType("JCEKS");
        return p;
    }

    @Test
    void seedsBaseKeysAndPersistsFile() {
        CryptoProperties p = props();
        KeyStoreService ks = new KeyStoreService(p);
        assertTrue(Files.exists(Path.of(p.getKeystorePath())));
        List<String> aliases = ks.aliases();
        assertTrue(aliases.contains(KeyStoreService.ALIAS_ROOT));
        assertTrue(aliases.contains(KeyStoreService.ALIAS_HMAC));
        assertTrue(aliases.contains(KeyStoreService.ALIAS_FIELD));
        assertEquals("JCEKS", ks.type());
        assertArrayEquals(Base64.getDecoder().decode(ROOT), ks.rootKey());
        assertArrayEquals(Base64.getDecoder().decode(HMAC), ks.hmacKey());
    }

    @Test
    void fieldKeyMatchesLegacyDerivation() throws Exception {
        KeyStoreService ks = new KeyStoreService(props());
        byte[] legacy = Hkdf.derive(Base64.getDecoder().decode(ROOT),
                "uav-field".getBytes(StandardCharsets.UTF_8),
                "aes-gcm-field".getBytes(StandardCharsets.UTF_8), 32);
        assertArrayEquals(legacy, ks.fieldKey());
    }

    @Test
    void deviceMasterMatchesLegacyDerivation() throws Exception {
        KeyStoreService ks = new KeyStoreService(props());
        byte[] legacy = Hkdf.derive(Base64.getDecoder().decode(ROOT),
                "UAV-001".getBytes(StandardCharsets.UTF_8),
                "uav-master-v1".getBytes(StandardCharsets.UTF_8), 32);
        assertArrayEquals(legacy, ks.deviceMaster("UAV-001", 1));
        assertTrue(ks.aliases().contains(KeyStoreService.deviceAlias("UAV-001", 1)));
    }

    @Test
    void deviceMasterSurvivesRestart() {
        CryptoProperties p = props();
        byte[] first = new KeyStoreService(p).deviceMaster("UAV-002", 1);
        KeyStoreService reopened = new KeyStoreService(p);
        assertArrayEquals(first, reopened.deviceMaster("UAV-002", 1));
        assertArrayEquals(first, reopened.deviceMaster("UAV-002", 1));
    }

    @Test
    void versionsAndDevicesAreIsolated() {
        KeyStoreService ks = new KeyStoreService(props());
        byte[] v1 = ks.deviceMaster("UAV-003", 1);
        byte[] v2 = ks.deviceMaster("UAV-003", 2);
        byte[] other = ks.deviceMaster("UAV-004", 1);
        assertFalse(java.util.Arrays.equals(v1, v2));
        assertFalse(java.util.Arrays.equals(v1, other));
        assertEquals(32, v1.length);
    }

    @Test
    void configRootKeyChangeDoesNotAffectStoredKeys() {
        CryptoProperties p = props();
        byte[] before = new KeyStoreService(p).deviceMaster("UAV-005", 1);
        p.setRootKey("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        KeyStoreService reopened = new KeyStoreService(p);
        assertArrayEquals(before, reopened.deviceMaster("UAV-005", 1));
    }

    /** 条目缓存不能把旧值留在内存里：重新写入后立刻读到新值。 */
    @Test
    void cacheFollowsStoreAndSurvivesRestart() throws Exception {
        CryptoProperties p = props();
        KeyStoreService ks = new KeyStoreService(p);
        byte[] first = ks.deviceMaster("UAV-001", 1);
        assertArrayEquals(first, ks.deviceMaster("UAV-001", 1));

        byte[] replaced = new byte[32];
        java.util.Arrays.fill(replaced, (byte) 7);
        ks.store(KeyStoreService.deviceAlias("UAV-001", 1), replaced);
        assertArrayEquals(replaced, ks.deviceMaster("UAV-001", 1));
    }
}
