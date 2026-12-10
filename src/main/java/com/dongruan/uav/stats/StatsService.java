package com.dongruan.uav.stats;

import com.dongruan.uav.airspace.AirspaceService;
import com.dongruan.uav.airspace.ZoneHit;
import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.telemetry.PacketCodec;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 统计聚合。里程和空域热度要解密遥测，所以只取最近一段的样本，
 * 不扫全表——全表解密在数据量上来后会拖垮接口。
 */
@Service
public class StatsService {

    private static final Logger log = LoggerFactory.getLogger(StatsService.class);
    private static final int SAMPLE_LIMIT = 800;

    private final JdbcTemplate jdbc;
    private final KeyService keys;
    private final AirspaceService airspace;
    private final ObjectMapper json = new ObjectMapper();

    public StatsService(JdbcTemplate jdbc, KeyService keys, AirspaceService airspace) {
        this.jdbc = jdbc;
        this.keys = keys;
        this.airspace = airspace;
    }

    public Map<String, Object> overview() {
        long now = System.currentTimeMillis();
        Map<String, Object> m = new LinkedHashMap<>();

        int deviceTotal = n("select count(*) from uav_device");
        int deviceActive = n("select count(distinct device_id) from telemetry_log where ts > ?",
                now - 5 * 60_000L);
        m.put("devices", Map.of("total", deviceTotal, "active", deviceActive));

        int planTotal = n("select count(*) from flight_plan");
        int planReleased = n("select count(*) from flight_plan where status = 'RELEASED'");
        int planPending = n("select count(*) from flight_plan where status in ('SUBMITTED','DEPT_APPROVED')");
        m.put("plans", Map.of("total", planTotal, "released", planReleased, "pending", planPending));

        int alertTotal = n("select count(*) from alert_record");
        int alertOpen = n("select count(*) from alert_record where status = 'OPEN'");
        m.put("alerts", Map.of("total", alertTotal, "open", alertOpen, "byType", alertByType()));

        // 飞行时长按已放行计划的时间窗累加（分钟）
        Long minutes = jdbc.queryForObject(
                "select coalesce(sum(end_time - start_time), 0) from flight_plan where status = 'RELEASED'",
                Long.class);
        m.put("flights", Map.of(
                "sorties", planReleased,
                "totalMinutes", (minutes == null ? 0 : minutes) / 60_000L));

        m.put("approval", Map.of("avgMinutes", avgApprovalMinutes()));

        List<Map<String, Object>> daily = jdbc.queryForList(
                "select cast(triggered_at as date) d, count(*) c from alert_record "
                        + "group by cast(triggered_at as date) order by d desc limit 7");
        m.put("dailyAlerts", daily);

        Sample sm = sample(now);
        m.put("mileageKm", Math.round(sm.meters / 100.0) / 10.0);
        m.put("zoneHeat", sm.zoneHeat);
        m.put("samplePoints", sm.points);
        return m;
    }

    private Map<String, Integer> alertByType() {
        Map<String, Integer> out = new LinkedHashMap<>();
        jdbc.query("select alert_type t, count(*) c from alert_record group by alert_type order by c desc",
                rs -> {
                    out.put(rs.getString("t"), rs.getInt("c"));
                });
        return out;
    }

    /**
     * 审批时效：计划创建到最终放行的平均耗时。
     * 时间差在 Java 侧算，H2 的 datediff('SECOND', ...) 与 MySQL 的 timestampdiff 方言不同。
     */
    private long avgApprovalMinutes() {
        long[] sum = {0};
        int[] n = {0};
        jdbc.query("select created_at, updated_at from flight_plan where status = 'RELEASED'", rs -> {
            java.sql.Timestamp c = rs.getTimestamp("created_at");
            java.sql.Timestamp u = rs.getTimestamp("updated_at");
            if (c == null || u == null) {
                return;
            }
            sum[0] += (u.getTime() - c.getTime()) / 1000;
            n[0]++;
        });
        return n[0] == 0 ? 0 : sum[0] / n[0] / 60;
    }

    private record Sample(double meters, Map<String, Integer> zoneHeat, int points) {
    }

    /**
     * 取最近一段遥测解密，算累计里程和空域热度。
     */
    private Sample sample(long now) {
        double[] meters = {0};
        Map<String, Integer> heat = new LinkedHashMap<>();
        Map<String, double[]> last = new HashMap<>();
        int[] count = {0};
        String sql = "select device_id, seq, ts, key_version, raw_cipher from telemetry_log "
                + "where ts > ? order by device_id, ts asc limit " + SAMPLE_LIMIT;
        jdbc.query(sql, rs -> {
            try {
                String dev = rs.getString("device_id");
                long seq = rs.getLong("seq");
                long ts = rs.getLong("ts");
                int kv = rs.getInt("key_version");
                byte[] raw = Base64.getDecoder().decode(rs.getString("raw_cipher"));
                PacketCodec.Parsed p = PacketCodec.decode(raw);
                byte[] plain = AesGcm.decrypt(keys.sessionKey(dev, kv), p.nonce(),
                        PacketCodec.aad(dev, seq, ts), p.cipherText());
                Map<String, Object> body = json.readValue(new String(plain, StandardCharsets.UTF_8),
                        new TypeReference<LinkedHashMap<String, Object>>() {
                        });
                double lat = ((Number) body.get("lat")).doubleValue();
                double lng = ((Number) body.get("lng")).doubleValue();

                double[] prev = last.get(dev);
                if (prev != null) {
                    meters[0] += dist(prev[0], prev[1], lat, lng);
                }
                last.put(dev, new double[]{lat, lng});
                count[0]++;

                for (ZoneHit h : airspace.hitTest(lng, lat)) {
                    heat.merge(h.zoneCode(), 1, Integer::sum);
                }
            } catch (Exception e) {
                log.debug("sample skip: {}", e.getMessage());
            }
        }, now - 24 * 3600_000L);
        return new Sample(meters[0], heat, count[0]);
    }

    private static double dist(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    private int n(String sql, Object... args) {
        Integer v = jdbc.queryForObject(sql, Integer.class, args);
        return v == null ? 0 : v;
    }
}
