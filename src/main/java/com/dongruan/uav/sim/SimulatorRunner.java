package com.dongruan.uav.sim;

import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.mqtt.MqttLinkProperties;
import com.dongruan.uav.mqtt.MqttTls;
import com.dongruan.uav.telemetry.PacketCodec;
import com.dongruan.uav.telemetry.TelemetryCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 机载通信模拟端。单进程内跑 N 个假设备，各自持独立会话密钥，1 Hz 上报加密报文。
 * 启动方式见 README（--sim.enabled=true）。
 *
 * <p>链路有两条：HTTP 上报（默认）与 MQTT 5.0 over TLS 1.3（--sim.mqtt=true）。
 * 两条链路的应用层报文完全一致，MQTT 只换传输通道。
 */
@Component
@ConditionalOnProperty(prefix = "sim", name = "enabled", havingValue = "true")
public class SimulatorRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SimulatorRunner.class);

    private final SimProperties props;
    private final KeyService keys;
    private final MqttLinkProperties mqttProps;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, MqttClient> clients = new ConcurrentHashMap<>();

    public SimulatorRunner(SimProperties props, KeyService keys, MqttLinkProperties mqttProps) {
        this.props = props;
        this.keys = keys;
        this.mqttProps = mqttProps;
    }

    @Override
    public void run(String... args) {
        int n = props.getDevices();
        log.info("simulator start: {} devices -> {} ({})", n, props.getTarget(),
                props.isMqtt() ? "MQTT 5.0 over " + mqttProps.getTlsProtocol() : "HTTP");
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
            List<byte[]> pending = new ArrayList<>();
            if (props.isMqtt()) {
                try {
                    connectMqtt(deviceId, flying, alt);
                } catch (Exception e) {
                    log.warn("mqtt connect failed {}: {}", deviceId, e.getMessage());
                    continue;
                }
            }
            pool.scheduleAtFixedRate(
                    () -> send(deviceId, seq, pos, alt, batt, flying, tick, fixedNonce, pending),
                    0, 1000, TimeUnit.MILLISECONDS);
        }
    }

    private void send(String deviceId, AtomicLong seqRef, double[] pos,
                      double[] alt, double[] batt, boolean[] flying, long[] tick,
                      byte[][] fixedNonce, List<byte[]> pending) {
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

            double lat = pos[0] + random.nextGaussian() * 1e-5;
            double lng = pos[1];
            double hdg = random.nextDouble() * 359;
            int sats = 10 + random.nextInt(9);

            byte[] plain;
            if (props.isBinary()) {
                // 字段裁剪 + 定长二进制编码，弱网下少占一半带宽
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("lat", lat);
                body.put("lng", lng);
                body.put("alt", alt[0]);
                body.put("spd", spd);
                body.put("hdg", hdg);
                body.put("batt", batt[0]);
                body.put("sats", sats);
                body.put("pitch", pitch);
                body.put("roll", roll);
                plain = TelemetryCodec.encode(body);
            } else {
                plain = String.format(java.util.Locale.ROOT,
                        "{\"lat\":%.6f,\"lng\":%.6f,\"alt\":%.1f,\"spd\":%.1f,"
                                + "\"hdg\":%.1f,\"batt\":%.1f,\"sats\":%d,\"pitch\":%.1f,\"roll\":%.1f}",
                        lat, lng, alt[0], spd, hdg, batt[0], sats, pitch, roll)
                        .getBytes(StandardCharsets.UTF_8);
            }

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
            byte[] ct = AesGcm.encrypt(key, nonce, aad, plain);
            byte[] packet = PacketCodec.encode(seq, ts, nonce, ct);

            pending.add(packet);
            if (pending.size() >= Math.max(1, props.getBatchSize())) {
                flush(deviceId, pending);
                pending.clear();
            }

            // MQTT 链路下指令由订阅回调触发，只有 HTTP 链路才需要轮询
            if (!props.isMqtt() && ++tick[0] % 3 == 0) {
                pollCommands(deviceId, flying, alt);
            }
        } catch (Exception e) {
            log.debug("send failed {}: {}", deviceId, e.getMessage());
        }
    }

    /**
     * 上报：MQTT 链路逐条发布到设备主题；HTTP 链路攒够一批走聚合接口，
     * 一条一条发则走单包接口。两条路径的密码学流程完全一样。
     */
    private void flush(String deviceId, List<byte[]> packets) throws Exception {
        if (props.isMqtt()) {
            MqttClient c = clients.get(deviceId);
            if (c == null || !c.isConnected()) {
                return;
            }
            for (byte[] packet : packets) {
                MqttMessage msg = new MqttMessage(packet);
                msg.setQos(mqttProps.getQos());
                c.publish("uav/" + deviceId + "/telemetry/v" + props.getKeyVersion(), msg);
            }
            return;
        }
        if (packets.size() == 1) {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getTarget() + "/api/telemetry/ingest"))
                    .header("Content-Type", "application/octet-stream")
                    .header("X-Device-Id", deviceId)
                    .header("X-Key-Version", String.valueOf(props.getKeyVersion()))
                    .timeout(Duration.ofSeconds(3))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(packets.get(0)))
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
            return;
        }
        List<String> b64 = new ArrayList<>(packets.size());
        for (byte[] p : packets) {
            b64.add(Base64.getEncoder().encodeToString(p));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("deviceId", deviceId);
        payload.put("keyVersion", props.getKeyVersion());
        payload.put("packets", b64);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(props.getTarget() + "/api/telemetry/ingest-batch"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload),
                        StandardCharsets.UTF_8))
                .build();
        http.send(req, HttpResponse.BodyHandlers.discarding());
    }

    /**
     * MQTT 链路：每台设备一条 TLS 连接，订阅自己的下行指令主题。
     * 真实设备各自持自己的客户端证书，这里用同一套证书模拟，身份仍由应用层密钥保证。
     */
    private void connectMqtt(String deviceId, boolean[] flying, double[] alt) throws Exception {
        MqttClient c = new MqttClient(mqttProps.getBrokerUrl(), "uav-sim-" + deviceId);
        c.setCallback(new MqttCallback() {
            @Override
            public void messageArrived(String topic, MqttMessage message) {
                try {
                    JsonNode n = json.readTree(new String(message.getPayload(), StandardCharsets.UTF_8));
                    execute(deviceId, n.path("commandNo").asText(), n.path("commandType").asText(),
                            n.path("keyVersion").asInt(1), n.path("cipher").asText(), flying, alt);
                } catch (Exception e) {
                    log.debug("mqtt command parse failed {}: {}", deviceId, e.getMessage());
                }
            }

            @Override
            public void disconnected(MqttDisconnectResponse response) {
                log.debug("mqtt disconnected {}: {}", deviceId, response.getReasonString());
            }

            @Override
            public void mqttErrorOccurred(MqttException exception) {
                log.debug("mqtt error {}: {}", deviceId, exception.getMessage());
            }

            @Override
            public void deliveryComplete(IMqttToken token) {
            }

            @Override
            public void connectComplete(boolean reconnect, String serverURI) {
            }

            @Override
            public void authPacketArrived(int reasonCode, MqttProperties properties) {
            }
        });
        c.connect(MqttTls.options(mqttProps));
        c.subscribe("uav/" + deviceId + "/command", mqttProps.getQos());
        clients.put(deviceId, c);
    }

    /**
     * 模拟机载端拉取下行指令：解密 → 执行 → 回执。
     * MQTT 链路下指令由订阅回调送达，HTTP 链路下由轮询拿到，密码学流程完全一致。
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
                execute(deviceId, c.path("commandNo").asText(), c.path("commandType").asText(),
                        c.path("keyVersion").asInt(1), c.path("cipher").asText(), flying, alt);
            }
        } catch (Exception e) {
            log.debug("poll commands failed {}: {}", deviceId, e.getMessage());
        }
    }

    /** 解密指令密文并执行，随后回执。 */
    private void execute(String deviceId, String commandNo, String type, int kv,
                         String cipherB64, boolean[] flying, double[] alt) {
        int code = 0;
        String msg = "已执行 " + type;
        try {
            PacketCodec.Parsed p = PacketCodec.decode(Base64.getDecoder().decode(cipherB64));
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

    private void ack(String deviceId, String commandNo, int code, String msg) {
        try {
            String safe = msg.replace("\"", "'").replace("\n", " ");
            if (props.isMqtt()) {
                MqttClient c = clients.get(deviceId);
                if (c == null || !c.isConnected()) {
                    return;
                }
                String body = String.format("{\"commandNo\":\"%s\",\"code\":%d,\"msg\":\"%s\"}",
                        commandNo, code, safe);
                MqttMessage m = new MqttMessage(body.getBytes(StandardCharsets.UTF_8));
                m.setQos(mqttProps.getQos());
                c.publish("uav/" + deviceId + "/ack", m);
                return;
            }
            String body = String.format("{\"code\":%d,\"msg\":\"%s\"}", code, safe);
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
