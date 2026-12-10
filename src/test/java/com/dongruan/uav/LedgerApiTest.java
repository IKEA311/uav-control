package com.dongruan.uav;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 台账三件套：设备、飞手、空域。覆盖分页、关键字、字段级加密与盲索引、证照预警、点面判定。
 */
class LedgerApiTest extends ApiTestBase {

    @Test
    void devicePageReturnsSeededHundred() throws Exception {
        JsonNode data = ok(authGet("/api/devices?page=1&size=10", ADMIN));
        assertTrue(data.path("total").asLong() >= 100, "NFR-01 要求演示台账不少于 100 台");
        assertEquals(10, data.path("records").size());
        assertEquals("UAV-0001", data.path("records").get(0).path("deviceId").asText());
    }

    @Test
    void deviceKeywordFiltersByOwnerName() throws Exception {
        JsonNode data = ok(authGet("/api/devices?page=1&size=50&keyword=飞手1", ADMIN));
        assertTrue(data.path("total").asLong() > 0);
        for (JsonNode r : data.path("records")) {
            assertTrue(r.path("ownerName").asText().contains("飞手1"));
        }
    }

    @Test
    void sensitiveFieldsComeBackDecrypted() throws Exception {
        JsonNode data = ok(authGet("/api/devices?page=1&size=1", ADMIN));
        JsonNode d = data.path("records").get(0);
        // 库里存的是密文，出库由 MyBatis 插件解密，接口层不该再看到 enc: 前缀
        assertFalse(d.path("ownerIdCard").asText().startsWith("enc:"));
        assertFalse(d.path("ownerPhone").asText().startsWith("enc:"));
        assertTrue(d.path("ownerIdCard").asText().startsWith("5101"));
    }

    @Test
    void byPhoneUsesBlindIndex() throws Exception {
        JsonNode data = ok(authGet("/api/devices/by-phone?phone=13800000001", ADMIN));
        assertEquals(1, data.size());
        assertEquals("13800000001", data.get(0).path("ownerPhone").asText());
    }

    @Test
    void createDeviceAlsoCreatesKeyRegistry() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceId", "UAV-8001");
        body.put("model", "M30T");
        body.put("category", "小型");
        body.put("ownerName", "测试飞手");
        body.put("ownerIdCard", "510100199001010011");
        body.put("ownerPhone", "13900008001");
        JsonNode created = ok(authPost("/api/devices", DEVICE_ADMIN, body));
        assertEquals("UAV-8001", created.path("deviceId").asText());
        assertEquals("IN_STORE", created.path("status").asText());

        JsonNode keys = ok(authGet("/api/devices/UAV-8001/keys", ADMIN));
        assertEquals(1, keys.size());
        assertEquals(1, keys.get(0).path("keyVersion").asInt());
        assertEquals("ACTIVE", keys.get(0).path("status").asText());
    }

    @Test
    void duplicateDeviceIsRejected() throws Exception {
        fail(authPost("/api/devices", DEVICE_ADMIN, Map.of("deviceId", "UAV-0001")), 400);
    }

    @Test
    void blankDeviceIdIsRejected() throws Exception {
        fail(authPost("/api/devices", DEVICE_ADMIN, Map.of("deviceId", "  ")), 400);
    }

    @Test
    void rotateCreatesNextVersionAndRetiresOld() throws Exception {
        ok(authPost("/api/devices/UAV-0002/rotate", ADMIN, null));
        JsonNode keys = ok(authGet("/api/devices/UAV-0002/keys", ADMIN));
        assertEquals(2, keys.size());
        assertEquals(2, keys.get(0).path("keyVersion").asInt());
        assertEquals("ACTIVE", keys.get(0).path("status").asText());
        assertEquals("RETIRING", keys.get(1).path("status").asText());
    }

    @Test
    void pilotListAndExpiring() throws Exception {
        JsonNode list = ok(authGet("/api/pilots", PILOT));
        assertTrue(list.size() >= 10);

        JsonNode expiring = ok(authGet("/api/pilots/expiring?days=90", ADMIN));
        boolean found = false;
        for (JsonNode p : expiring) {
            if ("飞手3".equals(p.path("name").asText())) {
                found = true;
                assertTrue(p.path("expired").asBoolean(), "飞手3 的执照是故意设成过期的");
                assertTrue(p.path("daysLeft").asLong() < 0);
            }
        }
        assertTrue(found, "过期执照必须出现在预警列表里");
    }

    @Test
    void pilotCreateValidatesAndRejectsDuplicates() throws Exception {
        fail(authPost("/api/pilots", DEVICE_ADMIN, Map.of("name", "新飞手")), 400);
        fail(authPost("/api/pilots", DEVICE_ADMIN,
                Map.of("name", "飞手1", "licenseNo", "X-1")), 400);

        JsonNode created = ok(authPost("/api/pilots", DEVICE_ADMIN, Map.of(
                "name", "测试飞手A", "licenseNo", "5101-2026-0001",
                "licenseLevel", "多旋翼视距内", "allowedModels", "M30T")));
        assertEquals("ACTIVE", created.path("status").asText());
    }

    @Test
    void airspaceListAndHitTest() throws Exception {
        JsonNode zones = ok(authGet("/api/airspaces", PILOT));
        assertTrue(zones.size() >= 3);

        // 变电设施禁飞区的中心点
        JsonNode hits = ok(authGet("/api/airspaces/hit?lng=103.9365&lat=30.7565", PILOT));
        assertTrue(hits.size() >= 1);
        assertEquals("FORBIDDEN", hits.get(0).path("zoneType").asText(), "禁飞区应排在最前");

        JsonNode none = ok(authGet("/api/airspaces/hit?lng=116.4&lat=39.9", PILOT));
        assertEquals(0, none.size());
    }

    @Test
    void airspaceCreateValidatesGeoJson() throws Exception {
        fail(authPost("/api/airspaces", DEVICE_ADMIN, Map.of("zoneCode", "ZONE-T01")), 400);
        fail(authPost("/api/airspaces", DEVICE_ADMIN, Map.of(
                "zoneCode", "ZONE-T02", "name", "坏多边形", "zoneType", "FORBIDDEN",
                "geojson", "{\"type\":\"Point\",\"coordinates\":[103.9,30.7]}")), 400);
        fail(authPost("/api/airspaces", DEVICE_ADMIN, Map.of(
                "zoneCode", "ZONE-A01", "name", "重号", "zoneType", "FORBIDDEN",
                "geojson", "{\"type\":\"Polygon\",\"coordinates\":[[[103.9,30.7],[103.91,30.7],[103.91,30.71],[103.9,30.7]]]}")), 400);

        JsonNode created = ok(authPost("/api/airspaces", DEVICE_ADMIN, Map.of(
                "zoneCode", "ZONE-T03", "name", "测试禁飞区", "zoneType", "FORBIDDEN",
                "geojson", "{\"type\":\"Polygon\",\"coordinates\":[[[103.900,30.700],[103.910,30.700],[103.910,30.710],[103.900,30.700]]]}")));
        assertEquals("ACTIVE", created.path("status").asText());
        assertEquals(1, created.path("version").asInt());
    }
}
