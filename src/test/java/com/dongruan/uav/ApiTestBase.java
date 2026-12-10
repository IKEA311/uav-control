package com.dongruan.uav;

import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.telemetry.PacketCodec;
import com.dongruan.uav.telemetry.TelemetryCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 接口级测试的公共部分。
 *
 * <p>跑的是完整的 Spring 上下文（Security 过滤链、MyBatis 加解密插件、规则引擎都在），
 * 只是把库换成内存 H2、KeyStore 换成 target 下的独立文件，所以既能覆盖权限与加解密，
 * 又不会碰开发环境的数据。
 *
 * <p>五个演示账号的口令都是「用户名 + 123」，与 DataInitializer 保持一致。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class ApiTestBase {

    protected static final String ADMIN = "admin";
    protected static final String DISPATCHER = "dispatcher";
    protected static final String PILOT = "pilot";
    protected static final String DEVICE_ADMIN = "deviceadmin";
    protected static final String AUDITOR = "auditor";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper om;
    @Autowired
    protected KeyService keyService;

    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 登录取 JWT，同一个账号整个测试类只登一次。 */
    protected String token(String username) throws Exception {
        String cached = TOKENS.get(username);
        if (cached != null) {
            return cached;
        }
        String body = om.writeValueAsString(Map.of(
                "username", username, "password", username + "123"));
        String resp = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode n = om.readTree(resp);
        assertEquals(0, n.path("code").asInt(), "登录失败：" + resp);
        String token = n.path("data").path("token").asText();
        TOKENS.put(username, token);
        return token;
    }

    protected MockHttpServletRequestBuilder authGet(String url, String username) throws Exception {
        return get(url).header("Authorization", "Bearer " + token(username));
    }

    protected MockHttpServletRequestBuilder authPost(String url, String username, Object body)
            throws Exception {
        MockHttpServletRequestBuilder b = post(url)
                .header("Authorization", "Bearer " + token(username));
        if (body != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(body));
        }
        return b;
    }

    /** 执行请求并把响应体解析成 JSON。 */
    protected JsonNode call(MockHttpServletRequestBuilder builder) throws Exception {
        String resp = mvc.perform(builder).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return om.readTree(resp);
    }

    /** 业务成功：code == 0。 */
    protected JsonNode ok(MockHttpServletRequestBuilder builder) throws Exception {
        JsonNode n = call(builder);
        assertEquals(0, n.path("code").asInt(), "期望成功，实际：" + n);
        return n.path("data");
    }

    /** 业务失败：code 等于期望值。 */
    protected JsonNode fail(MockHttpServletRequestBuilder builder, int code) throws Exception {
        JsonNode n = call(builder);
        assertEquals(code, n.path("code").asInt(), "期望错误码 " + code + "，实际：" + n);
        return n;
    }

    /**
     * 按设备侧的格式造一条加密报文：二进制明文 → AES-256-GCM → seq|ts|nonce|密文。
     */
    protected byte[] packet(String deviceId, int keyVersion, long seq, long ts,
                            Map<String, Object> body) {
        byte[] plain = TelemetryCodec.encode(body);
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        byte[] key = keyService.sessionKey(deviceId, keyVersion);
        byte[] ct = AesGcm.encrypt(key, nonce, PacketCodec.aad(deviceId, seq, ts), plain);
        return PacketCodec.encode(seq, ts, nonce, ct);
    }

    protected static Map<String, Object> telemetry(double lat, double lng, double alt,
                                                   double spd, double batt) {
        return Map.of("lat", lat, "lng", lng, "alt", alt, "spd", spd,
                "hdg", 90.0, "batt", batt, "sats", 12, "pitch", 1.0, "roll", 1.0);
    }
}
