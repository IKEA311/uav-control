package com.dongruan.uav.mqtt;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 设备侧链路（MQTT 5.0 over TLS 1.3）配置。网关与机载模拟端共用同一套参数。
 */
@Data
@ConfigurationProperties(prefix = "uav.mqtt")
public class MqttLinkProperties {

    /** 关掉时系统仍走 HTTP 上报通道，默认关闭，避免无 Broker 时启动失败。 */
    private boolean enabled = false;

    /** ssl:// 表示走 TLS，端口一般是 8883。 */
    private String brokerUrl = "ssl://127.0.0.1:8883";
    private String clientId = "uav-gateway";
    private String username;
    private String password;

    /** 信任库（PKCS12 或 JKS），里面是签发 Broker 证书的 CA。 */
    private String trustStore;
    private String trustStorePassword;

    /** 客户端证书库（PKCS12），双向认证时用；留空则只验证服务端。 */
    private String keyStore;
    private String keyStorePassword;

    /** 报告要求 TLS 1.3，这里写死协议版本，不让 JDK 协商到 1.2。 */
    private String tlsProtocol = "TLSv1.3";

    /** 遥测与指令都用 QoS 1：至少一次送达，配合滑动窗口防重放。 */
    private int qos = 1;

    private int keepAliveSeconds = 30;
}
