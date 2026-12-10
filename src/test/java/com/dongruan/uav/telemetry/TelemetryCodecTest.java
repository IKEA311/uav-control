package com.dongruan.uav.telemetry;

import com.dongruan.uav.common.BizException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 难点三的明文编码：二进制与 JSON 两种格式都要能解，字段裁剪不能丢判定用的字段。
 */
class TelemetryCodecTest {

    private static Map<String, Object> sample() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lat", 30.756486);
        m.put("lng", 103.9365);
        m.put("alt", 102.1);
        m.put("spd", 7.5);
        m.put("hdg", 215.0);
        m.put("batt", 99.7);
        m.put("sats", 14);
        m.put("pitch", -3.5);
        m.put("roll", 2.25);
        return m;
    }

    @Test
    void binaryRoundTripKeepsAllFields() {
        byte[] plain = TelemetryCodec.encode(sample());
        assertEquals(TelemetryCodec.BINARY_LENGTH, plain.length);
        assertTrue(TelemetryCodec.isBinary(plain));

        Map<String, Object> back = TelemetryCodec.decode(plain);
        assertEquals(30.756486, ((Number) back.get("lat")).doubleValue(), 1e-9);
        assertEquals(103.9365, ((Number) back.get("lng")).doubleValue(), 1e-9);
        assertEquals(102.1, ((Number) back.get("alt")).doubleValue(), 0.01);
        assertEquals(7.5, ((Number) back.get("spd")).doubleValue(), 0.01);
        assertEquals(215.0, ((Number) back.get("hdg")).doubleValue(), 0.01);
        assertEquals(99.7, ((Number) back.get("batt")).doubleValue(), 0.01);
        assertEquals(14, ((Number) back.get("sats")).intValue());
        assertEquals(-3.5, ((Number) back.get("pitch")).doubleValue(), 0.01);
        assertEquals(2.25, ((Number) back.get("roll")).doubleValue(), 0.01);
    }

    @Test
    void binaryIsShorterThanJson() {
        byte[] binary = TelemetryCodec.encode(sample());
        byte[] json = ("{\"lat\":30.756486,\"lng\":103.9365,\"alt\":102.1,\"spd\":7.5,"
                + "\"hdg\":215.0,\"batt\":99.7,\"sats\":14,\"pitch\":-3.5,\"roll\":2.25}")
                .getBytes(StandardCharsets.UTF_8);
        assertTrue(binary.length < json.length,
                "二进制 " + binary.length + " 字节应短于 JSON " + json.length + " 字节");
    }

    @Test
    void unknownFieldsAreTrimmed() {
        Map<String, Object> body = sample();
        body.put("rawImage", "base64...");
        body.put("debugTrace", 42);
        byte[] plain = TelemetryCodec.encode(body);
        assertEquals(TelemetryCodec.BINARY_LENGTH, plain.length);
        assertFalse(TelemetryCodec.decode(plain).containsKey("rawImage"));
    }

    @Test
    void legacyJsonPlaintextStillDecodes() {
        byte[] json = "{\"lat\":30.75,\"lng\":103.93,\"alt\":80.0}".getBytes(StandardCharsets.UTF_8);
        assertFalse(TelemetryCodec.isBinary(json));
        Map<String, Object> m = TelemetryCodec.decode(json);
        assertEquals(30.75, ((Number) m.get("lat")).doubleValue(), 1e-9);
        assertEquals(80.0, ((Number) m.get("alt")).doubleValue(), 1e-9);
    }

    @Test
    void malformedJsonRejected() {
        BizException e = assertThrows(BizException.class,
                () -> TelemetryCodec.decode("not json".getBytes(StandardCharsets.UTF_8)));
        assertEquals(4002, e.getCode());
    }

    @Test
    void wrongBinaryLengthRejected() {
        byte[] plain = TelemetryCodec.encode(sample());
        byte[] truncated = java.util.Arrays.copyOf(plain, plain.length - 1);
        BizException e = assertThrows(BizException.class, () -> TelemetryCodec.decode(truncated));
        assertEquals(4002, e.getCode());
    }
}
