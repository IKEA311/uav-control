package com.dongruan.uav;

import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.telemetry.PacketCodec;
import com.dongruan.uav.telemetry.TelemetryCodec;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 设备侧上报通道：加密、认证、防重放、Nonce 复用、聚合上报与历史回放。
 *
 * <p>报文按设备侧的真实格式构造（seq|ts|nonce|AES-256-GCM 密文，AAD 绑定设备与序号），
 * 所以这些用例同时在验证密码学链路本身，而不是只验证接口返回 0。
 */
class TelemetryApiTest extends ApiTestBase {

    /** 序号与时间戳都取当前毫秒，保证每条报文唯一。 */
    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());

    private long nextSeq() {
        return SEQ.incrementAndGet();
    }

    private JsonNode ingest(String deviceId, int keyVersion, byte[] raw) throws Exception {
        return call(post("/api/telemetry/ingest")
                .header("X-Device-Id", deviceId)
                .header("X-Key-Version", String.valueOf(keyVersion))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
    }

    @Test
    void validPacketIsAcceptedAndDecrypted() throws Exception {
        String dev = "UAV-0001";
        long seq = nextSeq();
        long ts = System.currentTimeMillis();
        JsonNode n = ingest(dev, 1, packet(dev, 1, seq, ts,
                telemetry(30.7500, 103.9300, 80.0, 9.0, 66.0)));
        assertEquals(0, n.path("code").asInt(), "合法报文应被接受：" + n);
        assertEquals(seq, n.path("data").path("seq").asLong());
        assertEquals(30.75, n.path("data").path("lat").asDouble(), 1e-6);
    }

    @Test
    void replayedPacketIsRejected() throws Exception {
        String dev = "UAV-0011";
        long seq = nextSeq();
        long ts = System.currentTimeMillis();
        byte[] raw = packet(dev, 1, seq, ts, telemetry(30.75, 103.93, 50, 8, 70));
        assertEquals(0, ingest(dev, 1, raw).path("code").asInt());
        assertEquals(4013, ingest(dev, 1, raw).path("code").asInt(), "同一报文重放必须拒绝");
    }

    @Test
    void staleTimestampIsRejected() throws Exception {
        String dev = "UAV-0012";
        long ts = System.currentTimeMillis() - 60_000L;
        JsonNode n = ingest(dev, 1, packet(dev, 1, nextSeq(), ts, telemetry(30.75, 103.93, 50, 8, 70)));
        assertEquals(4012, n.path("code").asInt());
    }

    @Test
    void tamperedCiphertextFailsAuthentication() throws Exception {
        String dev = "UAV-0013";
        byte[] raw = packet(dev, 1, nextSeq(), System.currentTimeMillis(),
                telemetry(30.75, 103.93, 50, 8, 70));
        raw[raw.length - 1] ^= 0x01;
        JsonNode n = ingest(dev, 1, raw);
        assertEquals(4010, n.path("code").asInt(), "篡改一个字节也必须验不过：" + n);
    }

    @Test
    void tamperedDeviceIdBreaksAad() throws Exception {
        // AAD 绑了设备身份：拿 A 设备的报文冒充 B 设备，标签校验必须失败
        byte[] raw = packet("UAV-0014", 1, nextSeq(), System.currentTimeMillis(),
                telemetry(30.75, 103.93, 50, 8, 70));
        JsonNode n = ingest("UAV-0015", 1, raw);
        assertEquals(4010, n.path("code").asInt());
    }

    @Test
    void nonceReuseIsRejected() throws Exception {
        String dev = "UAV-0016";
        byte[] nonce = new byte[12];
        new java.security.SecureRandom().nextBytes(nonce);
        long seq1 = nextSeq();
        long ts1 = System.currentTimeMillis();
        byte[] key = keyService.sessionKey(dev, 1);

        byte[] plain = TelemetryCodec.encode(telemetry(30.75, 103.93, 50, 8, 70));
        byte[] raw1 = PacketCodec.encode(seq1, ts1, nonce,
                AesGcm.encrypt(key, nonce, PacketCodec.aad(dev, seq1, ts1), plain));
        assertEquals(0, ingest(dev, 1, raw1).path("code").asInt());

        long seq2 = nextSeq();
        long ts2 = System.currentTimeMillis();
        byte[] raw2 = PacketCodec.encode(seq2, ts2, nonce,
                AesGcm.encrypt(key, nonce, PacketCodec.aad(dev, seq2, ts2), plain));
        assertEquals(4017, ingest(dev, 1, raw2).path("code").asInt(),
                "同一密钥下 Nonce 复用必须拒绝");
    }

    @Test
    void unregisteredKeyVersionIsRejected() throws Exception {
        String dev = "UAV-0017";
        JsonNode n = ingest(dev, 9, packet(dev, 9, nextSeq(), System.currentTimeMillis(),
                telemetry(30.75, 103.93, 50, 8, 70)));
        assertEquals(4014, n.path("code").asInt());
        assertTrue(n.path("msg").asText().contains("未登记"));
    }

    @Test
    void malformedPacketIsRejected() throws Exception {
        JsonNode n = ingest("UAV-0018", 1, new byte[]{1, 2, 3, 4});
        assertEquals(4001, n.path("code").asInt());
    }

    @Test
    void batchReportsPerPacketResult() throws Exception {
        String dev = "UAV-0019";
        byte[] good = packet(dev, 1, nextSeq(), System.currentTimeMillis(),
                telemetry(30.75, 103.93, 50, 8, 70));
        byte[] bad = new byte[]{9, 9, 9};

        JsonNode data = ok(post("/api/telemetry/ingest-batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                        "deviceId", dev, "keyVersion", 1,
                        "packets", List.of(
                                Base64.getEncoder().encodeToString(good),
                                Base64.getEncoder().encodeToString(bad))))));
        assertEquals(2, data.path("total").asInt());
        assertEquals(1, data.path("accepted").asInt());
        assertEquals(1, data.path("rejected").asInt());
        assertEquals(0, data.path("results").get(0).path("code").asInt());
        assertEquals(4001, data.path("results").get(1).path("code").asInt());
    }

    @Test
    void batchValidatesRequest() throws Exception {
        fail(post("/api/telemetry/ingest-batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("keyVersion", 1, "packets", List.of()))), 4002);
        fail(post("/api/telemetry/ingest-batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of(
                        "deviceId", "UAV-0020", "packets", List.of("not-base64!!")))), 4002);
        fail(post("/api/telemetry/ingest-batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("deviceId", "UAV-0020", "packets", List.of()))), 4018);
    }

    @Test
    void historyDecryptsStoredCiphertext() throws Exception {
        String dev = "UAV-0021";
        long ts = System.currentTimeMillis();
        long seq = nextSeq();
        assertEquals(0, ingest(dev, 1, packet(dev, 1, seq, ts,
                telemetry(30.7511, 103.9311, 66.0, 7.5, 55.0))).path("code").asInt());

        JsonNode data = ok(authGet("/api/telemetry/history?deviceId=" + dev + "&minutes=10", ADMIN));
        assertTrue(data.size() >= 1);
        JsonNode pt = data.get(data.size() - 1);
        assertEquals(30.7511, pt.path("lat").asDouble(), 1e-6);
        assertEquals(103.9311, pt.path("lng").asDouble(), 1e-6);
        assertEquals(55.0, pt.path("batt").asDouble(), 1e-3);
    }
}
