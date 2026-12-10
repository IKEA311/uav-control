package com.dongruan.uav.sim;

import com.dongruan.uav.crypto.AesGcm;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.telemetry.PacketCodec;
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
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 机载通信模拟端。单进程内跑 N 个假设备，各自持独立会话密钥，1 Hz 上报加密报文。
 * 启动方式见 README（--sim.enabled=true）。
 */
@Component
@ConditionalOnProperty(prefix = "sim", name = "enabled", havingValue = "true")
public class SimulatorRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SimulatorRunner.class);

    private final SimProperties props;
    private final KeyService keys;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json = new ObjectMapper();

    public SimulatorRunner(SimProperties props, KeyService keys) {
        this.props = props;
        this.keys = keys;
    }

    @Override
    public void run(String... args) {
        int n = props.getDevices();
        log.info("simulator start: {} devices -> {}", n, props.getTarget());
        if (props.isReuseNonce()) {
            log.warn("sim.reuse-nonce=true：每台设备固定使用同一个 Nonce，服务端应从第二条起返回 4017");
        }
        ScheduledExecutorService pool = Executors.newScheduledThreadPool(
                Math.min(8, Math.max(1, n / 12)));
        for (int i = 1; i <= n; i++) {
            String deviceId = String.format("UAV-%04d", i);
            // 起始序号取当前秒级时间戳，保证模拟器重启后计数器仍然向前推进，
            // 不会被服务端防重放窗口误判为重放（真实设备应持久化计数器）。
            AtomicLong seq = new AtomicLong(System.currentTimeMillis() / 1000);
            // 混沌模式下前两台设备直接放在禁飞区里，其余设备电量随机偏低
            boolean inForbidden = props.isChaos() && i <= 2;
            double[] pos = inForbidden
                    ? new double[]{30.7565, 103.9365}
                    : new double[]{30.7500 + i * 0.00012, 103.9300 + (i % 10) * 0.0004};
            // 混沌模式下从 100m 起跳，十几秒就能越过 120m 真高限制
            double[] alt = {props.isChaos() ? 100.0 : 0.0};
            double[] batt = {props.isChaos() && i > 2 ? 6 + random.nextDouble() * 16 : 100.0};
            // 本地飞行状态：收到 LAND 后真高归零，收到 TAKEOFF 才重新爬升，
            // 这样指令执行结果在地图上看得见，不是只回一个 0。
            boolean[] flying = {true};
            long[] tick = {0L};
            byte[][] fixedNonce = {null};
            pool.scheduleAtFixedRate(() -> send(deviceId, seq, pos, alt, batt, flying, tick, fixedNonce),
                    0, 1000, TimeUnit.MILLISECONDS);
        }
    }

    private void send(String deviceId, AtomicLong seqRef, double[] pos,
                      double[] alt, double[] batt, boolean[] flying, long[] tick,
                      byte[][] fixedNonce) {
        try {
            long seq = seqRef.incrementAndGet();
            long ts = System.currentTimeMillis();
            double altCap = props.isChaos() ? 150.0 : 120.0;
            if (flying[0]) {
                alt[0] = Math.min(altCap, alt[0] + random.nextDouble() * 3);
            } else {
                alt[0] = 0.0;
            }
            batt[0] = Math.max(0.0, batt[0] - (props.isChaos() ? 0.3 : 0.01));
            double spd = 6 + random.nextDouble() * 3;
            double pitch = random.nextGaussian() * 6;
            double roll = random.nextGaussian() * 6;
            if (props.isChaos()) {
                if (random.nextDouble() < 0.25) {
                    spd = 18 + random.nextDouble() * 10;
                }
                if (random.nextDouble() < 0.15) {
                    pitch = 40 + random.nextDouble() * 30;
                }
            }

            String body = String.format(java.util.Locale.ROOT,
                    "{\"lat\":%.6f,\"lng\":%.6f,\"alt\":%.1f,\"spd\":%.1f,"
                            + "\"hdg\":%.1f,\"batt\":%.1f,\"sats\":%d,\"pitch\":%.1f,\"roll\":%.1f}",
                    pos[0] + random.nextGaussian() * 1e-5, pos[1], alt[0],
                    spd, random.nextDouble() * 359,
                    batt[0], 10 + random.nextInt(9), pitch, roll);

            byte[] nonce;
            if (props.isReuseNonce()) {
                // 故障注入：整台设备共用一个 Nonce，用于验证服务端的复用检测
                if (fixedNonce[0] == null) {
                    fixedNonce[0] = new byte[12];
                    random.nextBytes(fixedNonce[0]);
                }
                nonce = fixedNonce[0];
            } else {
                nonce = new byte[12];
                random.nextBytes(nonce);
            }
            byte[] key = keys.sessionKey(deviceId, props.getKeyVersion());
            byte[] aad = PacketCodec.aad(deviceId, seq, ts);
            byte[] ct = AesGcm.encrypt(key, nonce, aad, body.getBytes(StandardCharsets.UTF_8));
            byte[] packet = PacketCodec.encode(seq, ts, nonce, ct);

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getTarget() + "/api/telemetry/ingest"))
                    .header("Content-Type", "application/octet-stream")
                    .header("X-Device-Id", deviceId)
                    .header("X-Key-Version", String.valueOf(props.getKeyVersion()))
                    .timeout(Duration.ofSeconds(3))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(packet))
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());

            if (++tick[0] % 3 == 0) {
                pollCommands(deviceId, flying, alt);
            }
        } catch (Exception e) {
            log.debug("send failed {}: {}", deviceId, e.getMessage());
        }
    }

    /**
     * 模拟机载端拉取下行指令：解密 → 执行 → 回执。
     * 真实链路是 MQTT 订阅下行主题，这里用 HTTP 拉取，密码学流程完全一致。
     */
    private void pollCommands(String deviceId, boolean[] flying, double[] alt) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getTarget() + "/api/commands/pending"))
                    .header("X-Device-Id", deviceId)
                    .timeout(Duration.ofSeconds(3))
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return;
            }
            JsonNode arr = json.readTree(resp.body()).path("data");
            for (JsonNode c : arr) {
                String commandNo = c.path("commandNo").asText();
                String type = c.path("commandType").asText();
                int code = 0;
                String msg = "已执行 " + type;
                try {
                    int kv = c.path("keyVersion").asInt(1);
                    PacketCodec.Parsed p = PacketCodec.decode(
                            Base64.getDecoder().decode(c.path("cipher").asText()));
                    byte[] plain = AesGcm.decrypt(keys.sessionKey(deviceId, kv), p.nonce(),
                            PacketCodec.aad(deviceId, p.seq(), p.ts()), p.cipherText());
                    String payload = new String(plain, StandardCharsets.UTF_8);
                    switch (type) {
                        case "TAKEOFF" -> flying[0] = true;
                        case "LAND" -> {
                            flying[0] = false;
                            alt[0] = 0.0;
                        }
                        case "LOCK" -> flying[0] = false;
                        default -> {
                        }
                    }
                    log.debug("{} executed {} payload={}", deviceId, type, payload);
                } catch (Exception e) {
                    code = 5001;
                    msg = "解密或执行失败：" + e.getMessage();
                }
                ack(deviceId, commandNo, code, msg);
            }
        } catch (Exception e) {
            log.debug("poll commands failed {}: {}", deviceId, e.getMessage());
        }
    }

    private void ack(String deviceId, String commandNo, int code, String msg) {
        try {
            String body = String.format("{\"code\":%d,\"msg\":\"%s\"}", code,
                    msg.replace("\"", "'").replace("\n", " "));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getTarget() + "/api/commands/" + commandNo + "/ack"))
                    .header("Content-Type", "application/json")
                    .header("X-Device-Id", deviceId)
                    .timeout(Duration.ofSeconds(3))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            log.debug("ack failed {} {}: {}", deviceId, commandNo, e.getMessage());
        }
    }
}
