package com.dongruan.uav;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 认证与五类角色的接口准入。
 *
 * <p>权限规则集中在 SecurityConfig，这里按「能力表」逐条打一遍：
 * 该放行的必须放行，该拦的必须 403，否则就是配置与文档不一致。
 */
class AuthSecurityApiTest extends ApiTestBase {

    @Test
    void loginReturnsTokenAndRole() throws Exception {
        JsonNode data = ok(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("username", ADMIN, "password", "admin123"))));
        assertEquals("ADMIN", data.path("role").asText());
        assertEquals("系统管理员", data.path("realName").asText());
        assertFalse(data.path("token").asText().isBlank());
    }

    @Test
    void loginWithWrongPasswordIsRejected() throws Exception {
        fail(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("username", ADMIN, "password", "wrong"))), 401);
    }

    @Test
    void loginWithUnknownUserIsRejected() throws Exception {
        fail(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(Map.of("username", "nobody", "password", "x"))), 401);
    }

    @Test
    void anonymousCannotReadBusinessApi() throws Exception {
        mvc.perform(get("/api/devices")).andExpect(status().is4xxClientError());
    }

    @Test
    void brokenTokenIsRejected() throws Exception {
        mvc.perform(get("/api/devices").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void publicEndpointsNeedNoToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        mvc.perform(get("/index.html")).andExpect(status().isOk());
    }

    @Test
    void keyAndMetricsAreAdminOnly() throws Exception {
        ok(authGet("/api/keys/keystore", ADMIN));
        ok(authGet("/api/metrics/summary", ADMIN));
        mvc.perform(authGet("/api/keys/keystore", PILOT)).andExpect(status().isForbidden());
        mvc.perform(authGet("/api/metrics/summary", DISPATCHER)).andExpect(status().isForbidden());
        mvc.perform(authGet("/api/metrics/summary", AUDITOR)).andExpect(status().isForbidden());
    }

    @Test
    void auditIsReadableByAdminAndAuditorOnly() throws Exception {
        ok(authGet("/api/audit?page=1&size=5", ADMIN));
        ok(authGet("/api/audit?page=1&size=5", AUDITOR));
        mvc.perform(authGet("/api/audit", PILOT)).andExpect(status().isForbidden());
        mvc.perform(authGet("/api/audit", DEVICE_ADMIN)).andExpect(status().isForbidden());
    }

    @Test
    void auditorIsReadOnly() throws Exception {
        mvc.perform(authPost("/api/commands", AUDITOR,
                        Map.of("deviceId", "UAV-0001", "commandType", "HOVER")))
                .andExpect(status().isForbidden());
        mvc.perform(authPost("/api/devices", AUDITOR, Map.of("deviceId", "UAV-9001")))
                .andExpect(status().isForbidden());
    }

    @Test
    void ledgerWriteNeedsDeviceAdminOrAdmin() throws Exception {
        mvc.perform(authPost("/api/devices", PILOT, Map.of("deviceId", "UAV-9002")))
                .andExpect(status().isForbidden());
        mvc.perform(authPost("/api/pilots", DISPATCHER, Map.of("name", "x", "licenseNo", "y")))
                .andExpect(status().isForbidden());
    }

    @Test
    void approvalNeedsDispatcherOrAdmin() throws Exception {
        mvc.perform(authPost("/api/plans/1/dept-approve", PILOT, null))
                .andExpect(status().isForbidden());
        mvc.perform(authPost("/api/plans/1/control-approve", DEVICE_ADMIN, null))
                .andExpect(status().isForbidden());
    }

    @Test
    void deviceChannelNeedsNoJwt() throws Exception {
        // 设备侧通道不带 JWT，靠 X-Device-Id 头；缺头时按业务错误处理而不是 401
        JsonNode n = call(get("/api/commands/pending"));
        assertEquals(400, n.path("code").asInt());
        assertTrue(n.path("msg").asText().contains("设备身份"));
    }

    @Test
    void telemetryIngestNeedsNoJwtButNeedsHeaders() throws Exception {
        // 通道本身免登录，但缺 X-Device-Id 头必须被拒，不能当成合法报文收下
        JsonNode n = call(post("/api/telemetry/ingest")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(new byte[]{1, 2, 3}));
        assertNotEquals(0, n.path("code").asInt());
    }
}
