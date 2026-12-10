package com.dongruan.uav;

import com.dongruan.uav.alert.AlertCodes;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 告警工单、规则版本、审计留痕与飞行日志哈希链。
 *
 * <p>告警不是直接塞库：这里用一条飞进禁飞区的遥测把规则引擎整条链路跑起来，
 * 再验证工单流转、规则启停与版本发布、审计导出、日志链校验。
 */
class AlertAuditApiTest extends ApiTestBase {

    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());

    /** 变电设施禁飞区中心，落在里面必然触发 GEOFENCE。 */
    private static final double FORBIDDEN_LNG = 103.9365;
    private static final double FORBIDDEN_LAT = 30.7565;

    private void ingest(String deviceId, Map<String, Object> body) throws Exception {
        long seq = SEQ.incrementAndGet();
        byte[] raw = packet(deviceId, 1, seq, System.currentTimeMillis(), body);
        JsonNode n = call(post("/api/telemetry/ingest")
                .header("X-Device-Id", deviceId)
                .header("X-Key-Version", "1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
        assertEquals(0, n.path("code").asInt(), "上报应被接受：" + n);
    }

    private JsonNode alertOf(String deviceId, String ruleCode) throws Exception {
        JsonNode list = ok(authGet("/api/alerts?limit=200", ADMIN));
        for (JsonNode a : list) {
            if (deviceId.equals(a.path("deviceId").asText())
                    && ruleCode.equals(a.path("ruleCode").asText())) {
                return a;
            }
        }
        return null;
    }

    @Test
    void flyingIntoForbiddenZoneRaisesGeofenceAlert() throws Exception {
        String dev = "UAV-0031";
        ingest(dev, telemetry(FORBIDDEN_LAT, FORBIDDEN_LNG, 60, 6, 80));

        JsonNode alert = alertOf(dev, AlertCodes.GEOFENCE);
        assertTrue(alert != null, "闯入禁飞区必须产生 GEOFENCE 告警");
        assertEquals("CRITICAL", alert.path("level").asText());
        assertEquals("OPEN", alert.path("status").asText());
        // 设备还在库内，状态机拒绝返航，告警上要如实标成跳过而不是「已下发」
        assertEquals("RTL_SKIPPED", alert.path("autoAction").asText());
    }

    @Test
    void lowBatteryRaisesAlert() throws Exception {
        String dev = "UAV-0032";
        ingest(dev, telemetry(30.7450, 103.9250, 50, 5, 8));
        JsonNode alert = alertOf(dev, AlertCodes.LOW_BATTERY);
        assertTrue(alert != null, "电量低于 10% 必须告警");
        assertEquals("CRITICAL", alert.path("level").asText());
    }

    @Test
    void highAltitudeRaisesAlert() throws Exception {
        String dev = "UAV-0033";
        ingest(dev, telemetry(30.7450, 103.9250, 180, 5, 80));
        assertTrue(alertOf(dev, AlertCodes.HIGH_ALT) != null, "超过 120 米必须告警");
    }

    @Test
    void cryptoFailureRaisesLinkAlert() throws Exception {
        String dev = "UAV-0034";
        byte[] raw = packet(dev, 1, SEQ.incrementAndGet(), System.currentTimeMillis(),
                telemetry(30.7450, 103.9250, 50, 5, 80));
        raw[raw.length - 1] ^= 0x01;
        call(post("/api/telemetry/ingest")
                .header("X-Device-Id", dev)
                .header("X-Key-Version", "1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
        assertTrue(alertOf(dev, AlertCodes.CRYPTO) != null, "解密失败必须记链路异常告警");
    }

    @Test
    void alertWorkOrderLifecycle() throws Exception {
        String dev = "UAV-0035";
        ingest(dev, telemetry(FORBIDDEN_LAT, FORBIDDEN_LNG, 60, 6, 80));
        long id = alertOf(dev, AlertCodes.GEOFENCE).path("id").asLong();

        assertEquals("ACKED", ok(authPost("/api/alerts/" + id + "/ack", DISPATCHER,
                Map.of("comment", "已通知飞手"))).path("status").asText());
        // 只有 OPEN 能确认
        fail(authPost("/api/alerts/" + id + "/ack", DISPATCHER, null), 4004);

        assertEquals("CLOSED", ok(authPost("/api/alerts/" + id + "/close", DISPATCHER,
                Map.of("comment", "已返航"))).path("status").asText());
        fail(authPost("/api/alerts/" + id + "/close", DISPATCHER, null), 4004);
        fail(authPost("/api/alerts/999999/ack", DISPATCHER, null), 404);
    }

    @Test
    void alertStatsAndFilters() throws Exception {
        JsonNode stats = ok(authGet("/api/alerts/stats", ADMIN));
        assertTrue(stats.path("total").asInt() > 0);
        assertTrue(stats.path("byType").has("GEOFENCE"), "按告警类型统计：" + stats);

        JsonNode open = ok(authGet("/api/alerts?status=OPEN&level=CRITICAL&limit=50", ADMIN));
        for (JsonNode a : open) {
            assertEquals("OPEN", a.path("status").asText());
            assertEquals("CRITICAL", a.path("level").asText());
        }
    }

    @Test
    void ruleCatalogToggleAndPublish() throws Exception {
        JsonNode rules = ok(authGet("/api/alerts/rules", ADMIN));
        assertEquals(7, rules.size(), "七类告警规则都要在目录里");

        // 停用后规则不再生效，重新启用即恢复
        ok(authPost("/api/alerts/rules/R_OVER_SPEED/toggle?enabled=false", DISPATCHER, null));
        boolean enabled = false;
        for (JsonNode r : ok(authGet("/api/alerts/rules", ADMIN))) {
            if (AlertCodes.OVER_SPEED.equals(r.path("ruleCode").asText())) {
                enabled = r.path("enabled").asBoolean();
            }
        }
        assertFalse(enabled);
        ok(authPost("/api/alerts/rules/R_OVER_SPEED/toggle?enabled=true", DISPATCHER, null));

        // 发布新版本：条件、级别、动作都在配置里，改规则不改代码
        JsonNode v = ok(authPost("/api/alerts/rules/R_OVER_SPEED/versions", ADMIN, Map.of(
                "applyTo", "ALL", "conditionExpr", "spd > 12 => MINOR:NOTIFY",
                "remark", "限飞区速度上限收紧到 12 m/s")));
        assertTrue(v.path("ruleVersion").asInt() >= 2);

        // 语法错的条件直接拒绝，不进库
        fail(authPost("/api/alerts/rules/R_OVER_SPEED/versions", ADMIN, Map.of(
                "applyTo", "ALL", "conditionExpr", "spd > 12 MAJOR")), 4002);
        fail(authPost("/api/alerts/rules/NOT_A_RULE/versions", ADMIN, Map.of(
                "applyTo", "ALL", "conditionExpr", "spd > 12 => MINOR")), 404);
        fail(authPost("/api/alerts/rules/NOT_A_RULE/toggle?enabled=false", ADMIN, null), 404);
    }

    @Test
    void auditRecordsLoginAndOperations() throws Exception {
        token(PILOT);   // 确保有一条登录留痕
        JsonNode page = ok(authGet("/api/audit?category=LOGIN&page=1&size=20", AUDITOR));
        assertTrue(page.path("total").asLong() > 0);
        for (JsonNode r : page.path("records")) {
            assertEquals("LOGIN", r.path("category").asText());
        }

        JsonNode summary = ok(authGet("/api/audit/summary", AUDITOR));
        assertTrue(summary.path("total").asLong() > 0);
    }

    @Test
    void auditExportIsCsvAndItselfAudited() throws Exception {
        MockHttpServletResponse resp = mvc.perform(authGet("/api/audit/export?category=LOGIN", AUDITOR))
                .andReturn().getResponse();
        assertEquals(200, resp.getStatus());
        assertTrue(resp.getContentType().contains("text/csv"));
        assertTrue(resp.getHeader("Content-Disposition").contains("audit-log.csv"));
        String csv = resp.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(csv.lines().count() >= 2, "至少要有表头和一条记录");

        // 导出本身也要留痕
        JsonNode page = ok(authGet("/api/audit?category=EXPORT&page=1&size=5", ADMIN));
        assertTrue(page.path("total").asLong() > 0);
    }

    @Test
    void flightLogChainVerifies() throws Exception {
        JsonNode verify = ok(authGet("/api/logs/verify", AUDITOR));
        assertTrue(verify.path("ok").asBoolean(), "日志哈希链必须完整：" + verify);
        assertTrue(verify.path("total").asLong() > 0);

        JsonNode logs = ok(authGet("/api/logs?eventType=ALERT&limit=20", AUDITOR));
        for (JsonNode l : logs) {
            assertEquals("ALERT", l.path("eventType").asText());
        }
    }
}
