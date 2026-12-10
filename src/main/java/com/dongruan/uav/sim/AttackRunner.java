package com.dongruan.uav.sim;

import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.telemetry.PacketCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Random;

/**
 * 攻击测试用例。用同一套密钥构造报文，然后故意破坏某一环，验证网关侧能否拦住。
 * 启动：--attack.enabled=true（服务端需同时运行）
 */
@Component
@ConditionalOnProperty(prefix = "attack", name = "enabled", havingValue = "true")
public class AttackRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(AttackRunner.class);

    private final SimProperties props;
    private final KeyService keys;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json = new ObjectMapper();

    // 用 v1 仍在用的设备，避免撞上密钥生命周期演示里被吊销的 UAV-0001
    private final String deviceId = "UAV-0003";
    private int pass;
    private int total;

    public AttackRunner(SimProperties props, KeyService keys) {
        this.props = props;
        this.keys = keys;
    }

    @Override
    public void run(String... args) {
        log.info("=== 攻击测试开始，目标 {} ===", props.getTarget());
        long base = System.currentTimeMillis();

        byte[] normal = build(base, base, props.getKeyVersion(), false);
        expect("正常报文应被接收", normal, props.getKeyVersion(), 0);

        expect("重放同一报文", normal, props.getKeyVersion(), 4013);

        byte[] tampered = build(base + 1, base + 1, props.getKeyVersion(), true);
        expect("密文篡改 1 字节", tampered, props.getKeyVersion(), 4010);

        byte[] aadBroken = build(base + 2, base + 99, props.getKeyVersion(), false);
        expect("AAD 与报文头不一致", aadBroken, props.getKeyVersion(), 4010);

        // 用另一个版本的密钥加密，头部仍声称当前版本 → 解密必然失败
        byte[] wrongKey = build(base + 3, base + 3, props.getKeyVersion() + 1, false);
        expect("密钥版本错配", wrongKey, props.getKeyVersion(), 4010);

        byte[] wrongDev = build(base + 4, base + 4, props.getKeyVersion(), false);
        expect("设备身份与密钥不符", wrongDev, props.getKeyVersion(), 4010, "UAV-0002");

        // 第四类攻击：两份不同报文共用一个 Nonce。序号与时间戳都合法，防重放与认证标签都拦不住，
        // 只有应用层的 Nonce 登记能发现。
        byte[] fixedNonce = new byte[12];
        random.nextBytes(fixedNonce);
        byte[] firstUse = build(base + 5, base + 5, props.getKeyVersion(), false, fixedNonce);
        expect("同一 Nonce 首次使用", firstUse, props.getKeyVersion(), 0);
        byte[] reused = build(base + 6, base + 6, props.getKeyVersion(), false, fixedNonce);
        expect("Nonce 复用", reused, props.getKeyVersion(), 4017);

        log.info("=== 攻击测试结束：{}/{} 通过 ===", pass, total);
    }

    /**
     * @param headerSeq 报文头里的序号
     * @param aadSeq    计算 AAD 时用的序号（与 headerSeq 不同即模拟头部篡改）
     */
    private byte[] build(long headerSeq, long aadSeq, int keyVersion, boolean tamper) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return build(headerSeq, aadSeq, keyVersion, tamper, nonce);
    }

    private byte[] build(long headerSeq, long aadSeq, int keyVersion, boolean tamper, byte[] nonce) {
        long ts = System.currentTimeMillis();
        String body = "{\"lat\":30.7501,\"lng\":103.9300,\"alt\":120.0,"
                + "\"spd\":8.0,\"hdg\":275.0,\"batt\":78.0,\"sats\":14}";
        byte[] key = keys.sessionKey(deviceId, keyVersion);
        byte[] aad = PacketCodec.aad(deviceId, aadSeq, ts);
        byte[] ct = AesGcm.encrypt(key, nonce, aad, body.getBytes(StandardCharsets.UTF_8));
        if (tamper) {
            ct[ct.length - 1] ^= 0xFF;
        }
        return PacketCodec.encode(headerSeq, ts, nonce, ct);
    }

    private static String pad(String s) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < 16) {
            sb.append(' ');
        }
        return sb.toString();
    }

    private void expect(String name, byte[] packet, int keyVersion, int expectCode) {
        expect(name, packet, keyVersion, expectCode, deviceId);
    }

    private void expect(String name, byte[] packet, int keyVersion, int expectCode, String dev) {
        total++;
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getTarget() + "/api/telemetry/ingest"))
                    .header("Content-Type", "application/octet-stream")
                    .header("X-Device-Id", dev)
                    .header("X-Key-Version", String.valueOf(keyVersion))
                    .timeout(Duration.ofSeconds(5))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(packet))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode node = json.readTree(resp.body());
            int code = node.path("code").asInt(-1);
            String msg = node.path("msg").asText("");
            boolean ok = code == expectCode;
            if (ok) {
                pass++;
            }
            log.info("[{}] {}  期望={} 实际={}  {}", ok ? "PASS" : "FAIL", pad(name),
                    expectCode, code, msg);
        } catch (Exception e) {
            log.warn("[FAIL] {} 请求异常: {}", name, e.getMessage());
        }
    }
}
