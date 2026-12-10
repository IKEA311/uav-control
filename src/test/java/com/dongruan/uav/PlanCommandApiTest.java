package com.dongruan.uav;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 飞行计划审批流与遥控指令状态机。
 *
 * <p>两条主线：计划必须走「草稿 → 提交 → 部门审核 → 管制放行」，跳步直接拒；
 * 指令必须满足设备当前状态，非法转换拒绝并留审计，回执只认指令所属的设备。
 */
class PlanCommandApiTest extends ApiTestBase {

    private static final String ROUTE_OK =
            "{\"type\":\"LineString\",\"coordinates\":[[103.9210,30.7420],[103.9240,30.7440]]}";
    private static final String ROUTE_FORBIDDEN =
            "{\"type\":\"LineString\",\"coordinates\":[[103.9300,30.7500],[103.9365,30.7565]]}";

    /**
     * 造一条计划。slotHours 把时间窗往后错开，避免不同用例的计划互相判成冲突。
     */
    private Map<String, Object> plan(String deviceId, String route, int slotHours) {
        long base = System.currentTimeMillis() + slotHours * 3_600_000L;
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("deviceId", deviceId);
        p.put("pilotName", "飞手1");
        p.put("pilotLicense", "5101-2024-0001");
        p.put("routeGeojson", route);
        p.put("startTime", base + 3_600_000L);
        p.put("endTime", base + 7_200_000L);
        p.put("maxAlt", 80.0);
        p.put("taskType", "巡检");
        return p;
    }

    @Test
    void validateFlagsRouteCrossingForbiddenZone() throws Exception {
        JsonNode r = ok(authPost("/api/plans/validate", PILOT, plan("UAV-0003", ROUTE_FORBIDDEN, 1)));
        assertFalse(r.path("passed").asBoolean());
        assertTrue(r.path("violations").toString().contains("禁飞区"));
    }

    @Test
    void validatePassesForLegalRoute() throws Exception {
        JsonNode r = ok(authPost("/api/plans/validate", PILOT, plan("UAV-0003", ROUTE_OK, 2)));
        assertTrue(r.path("passed").asBoolean(), "合规航线不应有违规项：" + r);
    }

    @Test
    void validateRejectsUnknownPilotAndDevice() throws Exception {
        Map<String, Object> p = plan("UAV-0003", ROUTE_OK, 2);
        p.put("pilotName", "查无此人");
        JsonNode r = ok(authPost("/api/plans/validate", PILOT, p));
        assertFalse(r.path("passed").asBoolean());
        assertTrue(r.path("violations").toString().contains("飞手未登记"));
    }

    @Test
    void createRequiresDevicePilotAndRoute() throws Exception {
        fail(authPost("/api/plans", PILOT, Map.of("pilotName", "飞手1")), 400);
        fail(authPost("/api/plans", PILOT, Map.of("deviceId", "UAV-0003")), 400);
        Map<String, Object> p = plan("UAV-0003", ROUTE_OK, 2);
        p.put("routeGeojson", "{\"type\":\"Point\",\"coordinates\":[1,2]}");
        fail(authPost("/api/plans", PILOT, p), 400);
    }

    @Test
    void fullApprovalChain() throws Exception {
        JsonNode created = ok(authPost("/api/plans", PILOT, plan("UAV-0004", ROUTE_OK, 3)));
        long id = created.path("id").asLong();
        assertEquals("DRAFT", created.path("status").asText());

        assertEquals("SUBMITTED", ok(authPost("/api/plans/" + id + "/submit", PILOT, null))
                .path("status").asText());
        // 跳步：没做部门审核就放行，必须拒绝
        fail(authPost("/api/plans/" + id + "/control-approve", DISPATCHER, null), 4003);

        assertEquals("DEPT_APPROVED", ok(authPost("/api/plans/" + id + "/dept-approve",
                DISPATCHER, Map.of("comment", "材料齐全"))).path("status").asText());
        assertEquals("RELEASED", ok(authPost("/api/plans/" + id + "/control-approve",
                DISPATCHER, Map.of("comment", "空域无冲突"))).path("status").asText());

        JsonNode detail = ok(authGet("/api/plans/" + id, ADMIN));
        assertEquals(3, detail.path("approvals").size(), "提交、部门审核、管制放行各留一条");
        assertEquals("RELEASED", detail.path("plan").path("status").asText());

        // 已放行的计划不能再提交
        fail(authPost("/api/plans/" + id + "/submit", PILOT, null), 4003);
    }

    @Test
    void submitRejectsPlanCrossingForbiddenZone() throws Exception {
        JsonNode created = ok(authPost("/api/plans", PILOT, plan("UAV-0005", ROUTE_FORBIDDEN, 4)));
        long id = created.path("id").asLong();
        fail(authPost("/api/plans/" + id + "/submit", PILOT, null), 4001);

        // 校验报告要落库，前端能看到为什么被拦
        JsonNode after = ok(authGet("/api/plans/" + id, ADMIN)).path("plan");
        assertEquals("DRAFT", after.path("status").asText());
        assertTrue(after.path("checkReport").asText().contains("禁飞区"), "checkReport=" + after.path("checkReport").asText());
    }

    @Test
    void rejectFlow() throws Exception {
        JsonNode created = ok(authPost("/api/plans", PILOT, plan("UAV-0006", ROUTE_OK, 5)));
        long id = created.path("id").asLong();
        ok(authPost("/api/plans/" + id + "/submit", PILOT, null));
        assertEquals("REJECTED", ok(authPost("/api/plans/" + id + "/reject", DISPATCHER,
                Map.of("comment", "高度申报不实"))).path("status").asText());
        // 驳回后不能再驳回
        fail(authPost("/api/plans/" + id + "/reject", DISPATCHER, Map.of("comment", "再来一次")), 4002);
    }

    @Test
    void planListFiltersByStatus() throws Exception {
        JsonNode released = ok(authGet("/api/plans?status=RELEASED", ADMIN));
        for (JsonNode p : released) {
            assertEquals("RELEASED", p.path("status").asText());
        }
        fail(authGet("/api/plans/999999", ADMIN), 404);
    }

    // ---------------- 指令 ----------------

    private String newDevice(String deviceId) throws Exception {
        ok(authPost("/api/devices", ADMIN, Map.of(
                "deviceId", deviceId, "model", "M30T", "category", "小型",
                "ownerName", "指令测试", "ownerPhone", "1370000" + deviceId.hashCode() % 10000)));
        return deviceId;
    }

    @Test
    void commandLifecycleFromIssueToAck() throws Exception {
        String dev = newDevice("UAV-8101");
        JsonNode cmd = ok(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", dev, "commandType", "TAKEOFF",
                "payload", Map.of("alt", 60), "idemKey", "test-takeoff-8101")));
        String no = cmd.path("commandNo").asText();
        assertEquals("SENT", cmd.path("status").asText());
        assertFalse(cmd.path("cipher").asText().isBlank(), "指令明文不落库，只存密文");

        // 设备拉取：身份头必须与指令归属一致
        JsonNode pending = ok(get("/api/commands/pending").header("X-Device-Id", dev));
        assertEquals(1, pending.size());
        assertEquals(no, pending.get(0).path("commandNo").asText());

        // 别的设备来回执，必须拒绝
        fail(post("/api/commands/" + no + "/ack")
                .header("X-Device-Id", "UAV-0001")
                .contentType("application/json")
                .content("{\"code\":0,\"msg\":\"ok\"}"), 4005);

        JsonNode acked = ok(post("/api/commands/" + no + "/ack")
                .header("X-Device-Id", dev)
                .contentType("application/json")
                .content("{\"code\":0,\"msg\":\"已起飞\"}"));
        assertEquals("ACKED", acked.path("status").asText());

        // 回执成功后设备状态迁移到 FLYING
        JsonNode device = ok(authGet("/api/devices?page=1&size=300&keyword=" + dev, ADMIN))
                .path("records").get(0);
        assertEquals("FLYING", device.path("status").asText());

        // 重复回执按幂等处理
        assertEquals("ACKED", ok(post("/api/commands/" + no + "/ack")
                .header("X-Device-Id", dev)
                .contentType("application/json")
                .content("{\"code\":0}")).path("status").asText());

        JsonNode detail = ok(authGet("/api/commands/" + no, ADMIN));
        assertTrue(detail.path("trail").size() >= 2, "下发与回执都要留轨迹");
    }

    @Test
    void stateMachineRejectsIllegalTransition() throws Exception {
        String dev = newDevice("UAV-8102");
        // 设备在库内，不允许悬停
        fail(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", dev, "commandType", "HOVER")), 4002);
    }

    @Test
    void issueValidatesDeviceAndType() throws Exception {
        fail(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", "UAV-9999", "commandType", "TAKEOFF")), 4001);
        fail(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", "UAV-0001", "commandType", "FLY_AWAY")), 400);
        fail(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", "", "commandType", "TAKEOFF")), 400);
    }

    @Test
    void idempotentKeyIssuesOnlyOnce() throws Exception {
        String dev = newDevice("UAV-8103");
        Map<String, Object> req = Map.of("deviceId", dev, "commandType", "PARAM_SET",
                "payload", Map.of("maxSpeed", 12), "idemKey", "idem-8103");
        String first = ok(authPost("/api/commands", DISPATCHER, req)).path("commandNo").asText();
        String second = ok(authPost("/api/commands", DISPATCHER, req)).path("commandNo").asText();
        assertEquals(first, second, "同一幂等键重复提交应返回同一条指令");
    }

    @Test
    void ackWithoutDeviceHeaderIsRejected() throws Exception {
        String dev = newDevice("UAV-8104");
        String no = ok(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", dev, "commandType", "LOCK"))).path("commandNo").asText();
        fail(post("/api/commands/" + no + "/ack")
                .contentType("application/json").content("{\"code\":0}"), 4005);
        fail(post("/api/commands/NOT-EXIST/ack")
                .header("X-Device-Id", dev)
                .contentType("application/json").content("{\"code\":0}"), 4004);
    }

    @Test
    void commandListFilters() throws Exception {
        String dev = newDevice("UAV-8105");
        ok(authPost("/api/commands", DISPATCHER, Map.of(
                "deviceId", dev, "commandType", "LOCK")));
        JsonNode list = ok(authGet("/api/commands?deviceId=" + dev + "&status=SENT", ADMIN));
        assertEquals(1, list.size());
        assertEquals(dev, list.get(0).path("deviceId").asText());
    }
}
