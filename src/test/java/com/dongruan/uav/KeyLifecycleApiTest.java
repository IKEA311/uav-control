package com.dongruan.uav;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 密钥生命周期：托管载体、轮换、吊销、历史数据重加密，以及吊销后接入与回放的连带影响。
 *
 * <p>顺序就是运维实际操作顺序：先轮换、再吊销旧版本、最后把历史密文迁到新版本。
 * 中间任何一步抢跑（吊销在用版本、跳过重加密就回放）都必须被拒。
 */
class KeyLifecycleApiTest extends ApiTestBase {

    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());

    private void ingest(String deviceId, int keyVersion) throws Exception {
        long seq = SEQ.incrementAndGet();
        byte[] raw = packet(deviceId, keyVersion, seq, System.currentTimeMillis(),
                telemetry(30.7450, 103.9250, 50, 5, 80));
        JsonNode n = call(post("/api/telemetry/ingest")
                .header("X-Device-Id", deviceId)
                .header("X-Key-Version", String.valueOf(keyVersion))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
        assertEquals(0, n.path("code").asInt(), "上报应被接受：" + n);
    }

    @Test
    void keystoreIsReported() throws Exception {
        JsonNode ks = ok(authGet("/api/keys/keystore", ADMIN));
        assertEquals("JCEKS", ks.path("type").asText());
        assertTrue(ks.path("entries").asInt() > 0);
        assertTrue(ks.path("aliases").toString().contains("uav-root"));
    }

    @Test
    void keyStatusShowsVersionsAndCipherRows() throws Exception {
        String dev = "UAV-0041";
        ingest(dev, 1);
        JsonNode status = ok(authGet("/api/keys/" + dev, ADMIN));
        assertEquals(1, status.path("activeVersion").asInt());
        assertEquals(1, status.path("versions").size());
        assertEquals(1, status.path("cipherRows").get(0).path("rows").asLong());
    }

    @Test
    void activeVersionCannotBeRevoked() throws Exception {
        String dev = "UAV-0042";
        fail(authPost("/api/keys/" + dev + "/revoke?version=1&reason=test", ADMIN, null), 4005);
    }

    @Test
    void revokeBlocksIngestAndHistoryUntilReencrypted() throws Exception {
        String dev = "UAV-0043";
        ingest(dev, 1);
        ingest(dev, 1);

        JsonNode rotated = ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        assertEquals(2, rotated.path("keyVersion").asInt());
        assertEquals("ACTIVE", rotated.path("status").asText());

        // 旧版本进过渡期，仍可解密；吊销后一律拒绝
        JsonNode revoked = ok(authPost("/api/keys/" + dev + "/revoke?version=1&reason=泄露", ADMIN, null));
        assertEquals("REVOKED", revoked.path("status").asText());

        long seq = SEQ.incrementAndGet();
        byte[] raw = packet(dev, 1, seq, System.currentTimeMillis(),
                telemetry(30.7450, 103.9250, 50, 5, 80));
        JsonNode rejected = call(post("/api/telemetry/ingest")
                .header("X-Device-Id", dev)
                .header("X-Key-Version", "1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
        assertEquals(4014, rejected.path("code").asInt());

        // 还有吊销版本的密文没迁走，回放必须先拒绝
        fail(authGet("/api/telemetry/history?deviceId=" + dev + "&minutes=10", ADMIN), 4015);

        JsonNode task = ok(authPost("/api/keys/" + dev + "/reencrypt?fromVersion=1", ADMIN, null));
        assertEquals("RUNNING", task.path("status").asText());
        String taskNo = task.path("taskNo").asText();
        waitForTask(dev, taskNo);

        JsonNode after = ok(authGet("/api/keys/" + dev, ADMIN));
        for (JsonNode row : after.path("cipherRows")) {
            if (row.path("version").asInt() == 1) {
                assertEquals(0, row.path("rows").asLong(), "旧版本密文应已全部迁走");
            }
        }

        // 迁移完成后回放恢复
        JsonNode history = ok(authGet("/api/telemetry/history?deviceId=" + dev + "&minutes=10", ADMIN));
        assertEquals(2, history.size());
    }

    @Test
    void reencryptValidatesArguments() throws Exception {
        String dev = "UAV-0044";
        fail(authPost("/api/keys/" + dev + "/reencrypt?fromVersion=1", ADMIN, null), 4005);
        fail(authPost("/api/keys/" + dev + "/reencrypt?fromVersion=7", ADMIN, null), 4004);
        fail(authPost("/api/keys/" + dev + "/revoke?version=7", ADMIN, null), 4004);
    }

    @Test
    void rotateTwiceKeepsSingleActiveVersion() throws Exception {
        String dev = "UAV-0045";
        ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        JsonNode status = ok(authGet("/api/keys/" + dev, ADMIN));
        assertEquals(3, status.path("activeVersion").asInt());
        int active = 0;
        for (JsonNode v : status.path("versions")) {
            if ("ACTIVE".equals(v.path("status").asText())) {
                active++;
            }
        }
        assertEquals(1, active, "同一设备只能有一个在用版本");
    }

    private void waitForTask(String deviceId, String taskNo) throws Exception {
        for (int i = 0; i < 100; i++) {
            for (JsonNode t : ok(authGet("/api/keys/" + deviceId + "/tasks", ADMIN))) {
                if (taskNo.equals(t.path("taskNo").asText())
                        && !"RUNNING".equals(t.path("status").asText())) {
                    assertEquals("DONE", t.path("status").asText(), "重加密任务应成功：" + t);
                    return;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("重加密任务超时未完成：" + taskNo);
    }

    @Test
    void statsAndMetricsSummaries() throws Exception {
        JsonNode overview = ok(authGet("/api/stats/overview", ADMIN));
        assertTrue(overview.path("devices").path("total").asInt() >= 100);
        assertTrue(overview.has("plans"));
        assertTrue(overview.has("alerts"));

        JsonNode metrics = ok(authGet("/api/metrics/summary", ADMIN));
        assertEquals("memory", metrics.path("replayBackend").asText());
        assertEquals("memory", metrics.path("nonceBackend").asText());
        assertTrue(metrics.has("decrypt"));
    }

    @Test
    void deviceRotateEndpointMirrorsKeyService() throws Exception {
        String dev = "UAV-0046";
        JsonNode k = ok(authPost("/api/devices/" + dev + "/rotate", DEVICE_ADMIN, null));
        assertEquals(2, k.path("keyVersion").asInt());
        assertEquals(2, ok(authGet("/api/keys/" + dev, ADMIN)).path("activeVersion").asInt());
    }

    @Test
    void unknownDeviceKeyStatusIsEmpty() throws Exception {
        JsonNode status = ok(authGet("/api/keys/UAV-9999", ADMIN));
        assertEquals(0, status.path("versions").size());
        assertEquals(1, status.path("activeVersion").asInt(), "没有档案时按 v1 兜底");
    }

    @Test
    void metricsMarkEmptyPercentileWindow() throws Exception {
        // 覆盖点：分位窗口里有样本时 windowEmpty 必须是 false、p95 必须有值。
        // 反过来，窗口过期后分位数会静默变 0，前端靠这个标记区分「没样本」与「耗时为零」。
        ok(authPost("/api/commands", ADMIN, java.util.Map.of(
                "deviceId", "UAV-0061", "commandType", "TAKEOFF", "idemKey", "metrics-window")));
        JsonNode enc = ok(authGet("/api/metrics/summary", ADMIN)).path("commandEncrypt");
        assertTrue(enc.path("count").asLong() > 0, "指令加密应有样本：" + enc);
        assertFalse(enc.path("windowEmpty").asBoolean(), "刚下发的指令应在窗口内：" + enc);
        assertTrue(enc.path("p95").asDouble() > 0, "窗口内有样本时 p95 不能为 0：" + enc);
    }

    @Test
    void metricsEndpointIsNotReadableByOthers() throws Exception {
        // 覆盖点：运行指标只给系统管理员，其余角色一律 403
        mvc.perform(authGet("/api/metrics/summary", PILOT))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test
    void ingestWithRetiringVersionStillWorks() throws Exception {
        String dev = "UAV-0047";
        ingest(dev, 1);
        ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        // 过渡期版本只解密不加密，但设备还没换密钥时仍要能接入
        ingest(dev, 1);
        assertEquals(2, ok(authGet("/api/telemetry/history?deviceId=" + dev + "&minutes=10", ADMIN)).size());
    }

    @Test
    void mapOfIngestResultCarriesTelemetryFields() throws Exception {
        String dev = "UAV-0048";
        long seq = SEQ.incrementAndGet();
        byte[] raw = packet(dev, 1, seq, System.currentTimeMillis(),
                telemetry(30.7450, 103.9250, 50, 5, 80));
        JsonNode data = ok(post("/api/telemetry/ingest")
                .header("X-Device-Id", dev)
                .header("X-Key-Version", "1")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(raw));
        assertEquals(dev, data.path("deviceId").asText());
        assertEquals(50.0, data.path("alt").asDouble(), 1e-3);
        assertEquals(80.0, data.path("batt").asDouble(), 1e-3);
    }

    @Test
    void keyTaskListIsEmptyForFreshDevice() throws Exception {
        JsonNode tasks = ok(authGet("/api/keys/UAV-0049/tasks", ADMIN));
        assertEquals(0, tasks.size());
    }

    @Test
    void rotateThroughKeyControllerIsAudited() throws Exception {
        String dev = "UAV-0050";
        ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        JsonNode page = ok(authGet("/api/audit?category=OPERATION&page=1&size=50", ADMIN));
        boolean found = false;
        for (JsonNode r : page.path("records")) {
            if ("密钥轮换".equals(r.path("action").asText()) && dev.equals(r.path("target").asText())) {
                found = true;
            }
        }
        assertTrue(found, "密钥轮换必须留痕：" + page);
    }

    @Test
    void revokedVersionIsIdempotent() throws Exception {
        String dev = "UAV-0051";
        ok(authPost("/api/keys/" + dev + "/rotate", ADMIN, null));
        ok(authPost("/api/keys/" + dev + "/revoke?version=1", ADMIN, null));
        JsonNode again = ok(authPost("/api/keys/" + dev + "/revoke?version=1", ADMIN, null));
        assertEquals("REVOKED", again.path("status").asText());
    }

    @Test
    void historyLimitIsCapped() throws Exception {
        String dev = "UAV-0052";
        ingest(dev, 1);
        JsonNode data = ok(authGet("/api/telemetry/history?deviceId=" + dev
                + "&minutes=10&limit=99999", ADMIN));
        assertTrue(data.size() <= 2000);
    }
}
