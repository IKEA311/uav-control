package com.dongruan.uav.crypto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Java KeyStore 托管。一机一密的设备主密钥不再由代码凭空派生后只用内存，
 * 而是落到 KeyStore 文件里，密钥的生成、持有与销毁有了统一的载体。
 *
 * <p>条目约定：
 * <ul>
 *   <li>{@code uav-root} —— 根密钥，只在首次建库时写入，之后不再从配置读</li>
 *   <li>{@code uav-hmac} —— 盲索引 HMAC 密钥</li>
 *   <li>{@code uav-field} —— 字段级加密密钥</li>
 *   <li>{@code dev-{deviceId}-v{version}} —— 每台设备每个版本的主密钥</li>
 * </ul>
 *
 * <p>为什么用 JCEKS：JDK 的 PKCS12 实现只收非对称密钥条目，存不了 AES 这类对称密钥，
 * JCEKS 是 Java KeyStore 家族里支持 SecretKey 条目的那一档。
 *
 * <p>兼容老数据：库中已有的密文是按「根密钥经 HKDF 派生设备主密钥」加密的。
 * 设备主密钥条目缺失时仍然按同一路径派生再落库，派生结果与老数据完全一致，
 * 所以升级后历史遥测与字段密文照常能解。
 */
@Service
public class KeyStoreService {

    private static final Logger log = LoggerFactory.getLogger(KeyStoreService.class);

    public static final String ALIAS_ROOT = "uav-root";
    public static final String ALIAS_HMAC = "uav-hmac";
    public static final String ALIAS_FIELD = "uav-field";

    private final CryptoProperties props;
    private final Path path;
    private final KeyStore keyStore;
    private final char[] password;
    private final Object lock = new Object();
    /** 条目解密结果缓存。JCEKS 每次 getKey 都要跑一遍 PBE 解密，单次几十毫秒，
     *  列表接口一次要解上百个字段，不缓存直接把 200 QPS 的响应时间拖垮。 */
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    public KeyStoreService(CryptoProperties props) {
        this.props = props;
        this.password = props.getKeystorePassword().toCharArray();
        this.path = Paths.get(props.getKeystorePath());
        try {
            this.keyStore = KeyStore.getInstance(props.getKeystoreType());
            load();
            ensureBaseKeys();
        } catch (Exception e) {
            throw new IllegalStateException("初始化 KeyStore 失败：" + path, e);
        }
    }

    private void load() throws Exception {
        if (Files.exists(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                keyStore.load(in, password);
            }
            log.info("keystore loaded: {} ({} entries)", path, size());
            return;
        }
        keyStore.load(null, password);
        log.info("keystore not found, creating {}", path);
    }

    /**
     * 根密钥、HMAC 密钥与字段密钥：条目缺失时从配置写入。
     * 已有条目一律不动——改配置里的 root-key 不会影响已落库的密钥，
     * 否则历史密文会全部解不开。
     */
    private void ensureBaseKeys() throws Exception {
        boolean dirty = false;
        if (!contains(ALIAS_ROOT)) {
            store(ALIAS_ROOT, props.rootKeyBytes());
            dirty = true;
        }
        if (!contains(ALIAS_HMAC)) {
            store(ALIAS_HMAC, props.hmacKeyBytes());
            dirty = true;
        }
        if (!contains(ALIAS_FIELD)) {
            byte[] field;
            try {
                field = Hkdf.derive(rootKey(), "uav-field".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "aes-gcm-field".getBytes(java.nio.charset.StandardCharsets.UTF_8), 32);
            } catch (Exception e) {
                throw new IllegalStateException("派生字段密钥失败", e);
            }
            store(ALIAS_FIELD, field);
            dirty = true;
        }
        if (dirty) {
            flush();
            log.info("keystore seeded with root / hmac / field keys");
        }
    }

    public boolean contains(String alias) throws Exception {
        return keyStore.containsAlias(norm(alias));
    }

    public byte[] rootKey() {
        return read(ALIAS_ROOT);
    }

    public byte[] hmacKey() {
        return read(ALIAS_HMAC);
    }

    public byte[] fieldKey() {
        return read(ALIAS_FIELD);
    }

    /**
     * 设备主密钥。条目已存在直接取；不存在按老路径派生后落库。
     */
    public byte[] deviceMaster(String deviceId, int version) {
        String alias = deviceAlias(deviceId, version);
        byte[] cached = cache.get(alias);
        if (cached != null) {
            return cached.clone();
        }
        synchronized (lock) {
            try {
                if (keyStore.containsAlias(alias)) {
                    return read(alias);
                }
                byte[] derived = Hkdf.derive(rootKey(),
                        deviceId.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        ("uav-master-v" + version).getBytes(java.nio.charset.StandardCharsets.UTF_8), 32);
                store(alias, derived);
                flush();
                return derived;
            } catch (Exception e) {
                throw new IllegalStateException("读取设备主密钥失败：" + alias, e);
            }
        }
    }

    /** JCEKS 会把别名统一转成小写，这里先规范化，免得查不到自己刚写进去的条目。 */
    private static String norm(String alias) {
        return alias.toLowerCase(java.util.Locale.ROOT);
    }

    public static String deviceAlias(String deviceId, int version) {
        return norm("dev-" + deviceId + "-v" + version);
    }

    /** 写入一个对称密钥条目并落盘。 */
    public void store(String alias, byte[] key) throws Exception {
        synchronized (lock) {
            SecretKey sk = new SecretKeySpec(key, "AES");
            keyStore.setKeyEntry(norm(alias), sk, password, null);
            cache.put(norm(alias), key.clone());
        }
    }

    private byte[] read(String alias) {
        String a = norm(alias);
        byte[] cached = cache.get(a);
        if (cached != null) {
            return cached.clone();
        }
        synchronized (lock) {
            try {
                SecretKey sk = (SecretKey) keyStore.getKey(a, password);
                if (sk == null) {
                    throw new IllegalStateException("KeyStore 中没有条目：" + alias);
                }
                byte[] key = sk.getEncoded();
                cache.put(a, key.clone());
                return key.clone();
            } catch (Exception e) {
                throw new IllegalStateException("读取 KeyStore 条目失败：" + alias, e);
            }
        }
    }

    private void flush() throws Exception {
        synchronized (lock) {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(path)) {
                keyStore.store(out, password);
            }
        }
    }

    public int size() {
        synchronized (lock) {
            try {
                return keyStore.size();
            } catch (Exception e) {
                return -1;
            }
        }
    }

    public List<String> aliases() {
        synchronized (lock) {
            try {
                return Collections.list(keyStore.aliases());
            } catch (Exception e) {
                return new ArrayList<>();
            }
        }
    }

    public String path() {
        return path.toAbsolutePath().toString();
    }

    public String type() {
        return props.getKeystoreType();
    }
}
