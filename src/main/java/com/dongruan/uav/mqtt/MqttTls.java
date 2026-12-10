package com.dongruan.uav.mqtt;

import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

/**
 * 按配置装配 TLS 1.3 的 SSLSocketFactory 与连接参数。
 * 网关与机载端共用：同一个 Broker、同一套证书，只是 clientId 不同。
 */
public final class MqttTls {

    private MqttTls() {
    }

    public static MqttConnectionOptions options(MqttLinkProperties props) throws Exception {
        MqttConnectionOptions opts = new MqttConnectionOptions();
        opts.setCleanStart(true);
        opts.setAutomaticReconnect(true);
        opts.setKeepAliveInterval(props.getKeepAliveSeconds());
        opts.setConnectionTimeout(10);
        if (props.getUsername() != null && !props.getUsername().isBlank()) {
            opts.setUserName(props.getUsername());
            opts.setPassword(props.getPassword() == null
                    ? new byte[0] : props.getPassword().getBytes(StandardCharsets.UTF_8));
        }
        if (props.getBrokerUrl().startsWith("ssl")) {
            opts.setSocketFactory(socketFactory(props));
        }
        return opts;
    }

    public static SSLSocketFactory socketFactory(MqttLinkProperties props) throws Exception {
        TrustManagerFactory tmf = null;
        if (props.getTrustStore() != null && !props.getTrustStore().isBlank()) {
            KeyStore ts = load(props.getTrustStore(), props.getTrustStorePassword());
            tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);
        }
        KeyManagerFactory kmf = null;
        if (props.getKeyStore() != null && !props.getKeyStore().isBlank()) {
            KeyStore ks = load(props.getKeyStore(), props.getKeyStorePassword());
            kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, props.getKeyStorePassword() == null
                    ? new char[0] : props.getKeyStorePassword().toCharArray());
        }
        // 协议写死 TLSv1.3：报告要求设备侧链路走 TLS 1.3，不允许协商降级
        SSLContext ctx = SSLContext.getInstance(props.getTlsProtocol());
        ctx.init(kmf == null ? null : kmf.getKeyManagers(),
                tmf == null ? null : tmf.getTrustManagers(), null);
        return ctx.getSocketFactory();
    }

    private static KeyStore load(String path, String password) throws Exception {
        char[] pwd = password == null ? new char[0] : password.toCharArray();
        KeyStore ks;
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            // PKCS12 是 JDK 默认格式，JKS 也照样能读
            ks = KeyStore.getInstance("PKCS12");
            ks.load(in, pwd);
        } catch (Exception e) {
            try (InputStream in = Files.newInputStream(Path.of(path))) {
                ks = KeyStore.getInstance("JKS");
                ks.load(in, pwd);
            }
        }
        return ks;
    }
}
