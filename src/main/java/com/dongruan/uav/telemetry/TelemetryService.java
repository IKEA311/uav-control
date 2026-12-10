package com.dongruan.uav.telemetry;

import com.dongruan.uav.alert.AlertService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyLifecycleService;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.metrics.MetricsService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TelemetryService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);

    private final KeyService keys;
    private final ReplayGuard replayGuard;
    private final NonceGuard nonceGuard;
    private final TelemetryWebSocketHandler ws;
    private final AlertService alerts;
    private final JdbcTemplate jdbc;
    private final KeyLifecycleService keyLifecycle;
    private final MetricsService metrics;
    private final ObjectMapper json = new ObjectMapper();

    public TelemetryService(KeyService keys, ReplayGuard replayGuard, NonceGuard nonceGuard,
                            TelemetryWebSocketHandler ws, AlertService alerts, JdbcTemplate jdbc,
                            KeyLifecycleService keyLifecycle, MetricsService metrics) {
        this.keys = keys;
        this.keyLifecycle = keyLifecycle;
        this.metrics = metrics;
        this.replayGuard = replayGuard;
        this.nonceGuard = nonceGuard;
        this.ws = ws;
        this.alerts = alerts;
        this.jdbc = jdbc;
    }

    public Map<String, Object> ingest(String deviceId, int keyVersion, byte[] raw) {
        PacketCodec.Parsed p;
        try {
            p = PacketCodec.decode(raw);
        } catch (BizException e) {
            alerts.raiseCrypto(deviceId, "报文格式错误：" + e.getMessage());
            throw e;
        }

        try {
            replayGuard.check(deviceId, p.seq(), p.ts());
        } catch (BizException e) {
            // 重放、时间窗越界都算链路异常，记告警后再把异常抛给调用方
            alerts.raiseCrypto(deviceId, e.getMessage());
            throw e;
        }

        // 防重放挡不住 Nonce 复用：两份报文序号、时间戳都合法，只共用一个 Nonce
        try {
            nonceGuard.check(deviceId, p.nonce());
        } catch (BizException e) {
            alerts.raiseCrypto(deviceId, e.getMessage());
            throw e;
        }

        // 已吊销的版本一律拒绝接入，必须先重加密走完历史数据
        if (!keyLifecycle.usable(deviceId, keyVersion)) {
            String msg = keyLifecycle.rejectReason(deviceId, keyVersion);
            alerts.raiseCrypto(deviceId, msg);
            throw new BizException(4014, msg);
        }

        byte[] key = keys.sessionKey(deviceId, keyVersion);
        byte[] aad = PacketCodec.aad(deviceId, p.seq(), p.ts());
        byte[] plain;
        long t0 = System.nanoTime();
        try {
            plain = AesGcm.decrypt(key, p.nonce(), aad, p.cipherText());
        } catch (BizException e) {
            alerts.raiseCrypto(deviceId, e.getMessage());
            throw e;
        } finally {
            // 解密失败的也要计时，否则指标只统计成功路径，看着会偏乐观
            metrics.recordDecrypt(System.nanoTime() - t0);
        }

        Map<String, Object> body;
        try {
            body = json.readValue(new String(plain, StandardCharsets.UTF_8),
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
        } catch (Exception e) {
            alerts.raiseCrypto(deviceId, "明文不是合法 JSON");
            throw new BizException(4002, "明文不是合法 JSON：" + e.getMessage());
        }

        String cipherB64 = Base64.getEncoder().encodeToString(raw);
        jdbc.update("insert into telemetry_log(device_id, seq, ts, key_version, raw_cipher) "
                        + "values (?,?,?,?,?)",
                deviceId, p.seq(), p.ts(), keyVersion, cipherB64);
        metrics.recordSize(plain.length, raw.length, cipherB64.length());

        alerts.touch(deviceId);
        alerts.evaluate(deviceId, body);

        Map<String, Object> push = new LinkedHashMap<>();
        push.put("deviceId", deviceId);
        push.put("seq", p.seq());
        push.put("ts", p.ts());
        push.putAll(body);
        ws.broadcast(toJson(push));

        // 端到端时延：设备打的时间戳到服务端处理完成（含落库、告警评估、推送）
        metrics.recordE2e(System.currentTimeMillis() - p.ts());
        return push;
    }

    /**
     * 历史轨迹：按时间范围取密文，逐条解密后返回经纬度序列。
     * 密文落库、明文只在内存里出现，符合"数据不以明文落盘"的要求。
     */
    public List<Map<String, Object>> history(String deviceId, long from, long to, int limit) {
        // 有已吊销版本还残留密文时，先要求重加密，否则回放会缺段
        for (int v : keyLifecycle.revokedVersions(deviceId)) {
            if (keyLifecycle.rowsOf(deviceId, v) > 0) {
                throw new BizException(4015,
                        "存在已吊销版本 v" + v + " 的 " + keyLifecycle.rowsOf(deviceId, v)
                                + " 条密文，请先执行重加密再回放");
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        String sql = "select seq, ts, key_version, raw_cipher from telemetry_log "
                + "where device_id = ? and ts between ? and ? order by ts asc limit ?";
        jdbc.query(sql, rs -> {
            try {
                long seq = rs.getLong("seq");
                long ts = rs.getLong("ts");
                int kv = rs.getInt("key_version");
                String b64 = rs.getString("raw_cipher");
                PacketCodec.Parsed p = PacketCodec.decode(Base64.getDecoder().decode(b64));
                byte[] aad = PacketCodec.aad(deviceId, seq, ts);
                byte[] plain = AesGcm.decrypt(keys.sessionKey(deviceId, kv), p.nonce(), aad, p.cipherText());
                Map<String, Object> body = json.readValue(new String(plain, StandardCharsets.UTF_8),
                        new TypeReference<LinkedHashMap<String, Object>>() {
                        });
                Map<String, Object> pt = new LinkedHashMap<>();
                pt.put("ts", ts);
                pt.put("seq", seq);
                pt.put("lat", body.get("lat"));
                pt.put("lng", body.get("lng"));
                pt.put("alt", body.get("alt"));
                pt.put("spd", body.get("spd"));
                pt.put("batt", body.get("batt"));
                out.add(pt);
            } catch (Exception e) {
                log.warn("history decrypt skip: {}", e.getMessage());
            }
        }, deviceId, from, to, Math.min(limit, 2000));
        return out;
    }

    private String toJson(Map<String, Object> m) {
        try {
            return json.writeValueAsString(m);
        } catch (Exception e) {
            log.warn("serialize failed", e);
            return "{}";
        }
    }
}
