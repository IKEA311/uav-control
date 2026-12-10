package com.dongruan.uav.telemetry;

import com.dongruan.uav.alert.AlertService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyLifecycleService;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.metrics.MetricsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TelemetryService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);

    /** 一次聚合上报的报文条数上限。 */
    public static final int MAX_BATCH = 64;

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
            body = TelemetryCodec.decode(plain);
        } catch (BizException e) {
            alerts.raiseCrypto(deviceId, e.getMessage());
            throw e;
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
     * 多包聚合上报（报告难点三）。弱网下机载端把若干条报文攒成一次请求再发，
     * 省掉的是连接与往返开销；每条报文仍各自加密、各自过防重放与 Nonce 检查，
     * 一条不合规不影响同批其他报文。
     */
    public Map<String, Object> ingestBatch(String deviceId, int keyVersion, List<byte[]> packets) {
        if (packets == null || packets.isEmpty()) {
            throw new BizException(4018, "聚合上报至少要有一条报文");
        }
        if (packets.size() > MAX_BATCH) {
            throw new BizException(4018, "一次最多聚合 " + MAX_BATCH + " 条报文，实际 " + packets.size());
        }
        List<Map<String, Object>> results = new ArrayList<>(packets.size());
        int accepted = 0;
        for (byte[] raw : packets) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("seq", seqOf(raw));
            try {
                Map<String, Object> push = ingest(deviceId, keyVersion, raw);
                r.put("code", 0);
                r.put("msg", "ok");
                r.put("seq", push.get("seq"));
                accepted++;
            } catch (BizException e) {
                r.put("code", e.getCode());
                r.put("msg", e.getMessage());
            } catch (RuntimeException e) {
                // 落库冲突等非密码学失败也按条回报，不让整批跟着一起失败
                log.warn("batch item failed {}: {}", deviceId, e.getMessage());
                r.put("code", 5000);
                r.put("msg", e.getMessage());
            }
            results.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deviceId", deviceId);
        out.put("total", packets.size());
        out.put("accepted", accepted);
        out.put("rejected", packets.size() - accepted);
        out.put("results", results);
        return out;
    }

    private static Long seqOf(byte[] raw) {
        try {
            return PacketCodec.decode(raw).seq();
        } catch (RuntimeException e) {
            return null;
        }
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
                Map<String, Object> body = TelemetryCodec.decode(plain);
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
