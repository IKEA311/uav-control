package com.dongruan.uav.mqtt;

import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLSocketFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备侧链路的连接参数装配。
 *
 * <p>不连真实 Broker：这里只验证参数与 TLS 上下文按配置装配，
 * 协议版本必须是 TLSv1.3、ssl:// 才装配套接字工厂、证书路径写错要报错而不是静默降级。
 */
class MqttTlsTest {

    private MqttLinkProperties props(String url) {
        MqttLinkProperties p = new MqttLinkProperties();
        p.setBrokerUrl(url);
        p.setKeepAliveSeconds(45);
        p.setQos(1);
        return p;
    }

    @Test
    void plainBrokerNeedsNoSocketFactory() throws Exception {
        MqttConnectionOptions opts = MqttTls.options(props("tcp://127.0.0.1:1883"));
        assertTrue(opts.isCleanStart());
        assertTrue(opts.isAutomaticReconnect());
        assertEquals(45, opts.getKeepAliveInterval());
        assertNull(opts.getSocketFactory(), "非 ssl:// 不该装配 TLS");
    }

    @Test
    void credentialsAreSetOnlyWhenPresent() throws Exception {
        MqttLinkProperties p = props("tcp://127.0.0.1:1883");
        p.setUsername("uav");
        p.setPassword("secret");
        MqttConnectionOptions opts = MqttTls.options(p);
        assertEquals("uav", opts.getUserName());
        assertEquals("secret", new String(opts.getPassword()));

        MqttConnectionOptions anonymous = MqttTls.options(props("tcp://127.0.0.1:1883"));
        assertNull(anonymous.getUserName());
    }

    @Test
    void sslBrokerGetsTls13SocketFactory() throws Exception {
        MqttLinkProperties p = props("ssl://127.0.0.1:8883");
        assertEquals("TLSv1.3", p.getTlsProtocol());
        SSLSocketFactory sf = MqttTls.socketFactory(p);
        assertNotNull(sf);
        assertNotNull(MqttTls.options(p).getSocketFactory());
        // 没配证书库时用 JDK 默认信任链，握手参数仍然锁在 TLSv1.3
        javax.net.ssl.SSLSocket socket = (javax.net.ssl.SSLSocket) sf.createSocket();
        assertTrue(java.util.Arrays.asList(socket.getEnabledProtocols()).contains("TLSv1.3"),
                "必须启用 TLSv1.3，实际：" + java.util.Arrays.toString(socket.getEnabledProtocols()));
        socket.close();
    }

    @Test
    void missingTrustStoreFailsFast() {
        MqttLinkProperties p = props("ssl://127.0.0.1:8883");
        p.setTrustStore("/tmp/not-exists-uav-truststore.p12");
        p.setTrustStorePassword("uav-mqtt");
        assertThrows(Exception.class, () -> MqttTls.socketFactory(p));
    }

    @Test
    void unknownProtocolIsRejected() {
        MqttLinkProperties p = props("ssl://127.0.0.1:8883");
        p.setTlsProtocol("SSLv2Hello");
        assertThrows(Exception.class, () -> MqttTls.socketFactory(p));
    }

    @Test
    void emptyKeyStorePathIsIgnored() throws Exception {
        MqttLinkProperties p = props("ssl://127.0.0.1:8883");
        p.setKeyStore("  ");
        p.setTrustStore("");
        assertNotNull(MqttTls.socketFactory(p));
    }
}
