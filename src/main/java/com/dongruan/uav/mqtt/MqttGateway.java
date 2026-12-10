package com.dongruan.uav.mqtt;

import com.dongruan.uav.command.CommandService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.telemetry.TelemetryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 设备侧链路网关（报告第 2、5 章：设备经 TLS 1.3 通道向 MQTT 5.0 主题发布遥测，
 * 网关订阅后解密校验）。
 *
 * <p>主题约定：
 * <ul>
 *   <li>{@code uav/{deviceId}/telemetry/v{keyVersion}} —— 上行遥测，载荷是整包密文</li>
 *   <li>{@code uav/{deviceId}/command} —— 下行指令，载荷是指令密文与元数据</li>
 *   <li>{@code uav/{deviceId}/ack} —— 上行回执，载荷是 JSON</li>
 * </ul>
 *
 * <p>应用层报文与 HTTP 通道完全一致：MQTT 只负责把字节送到，身份与完整性仍由
 * 一机一密 + AES-256-GCM 的 AAD 保证，所以两条通道可以并存、互为备份。
 */
@Component
@ConditionalOnProperty(prefix = "uav.mqtt", name = "enabled", havingValue = "true")
public class MqttGateway implements MqttCallback {

    private static final Logger log = LoggerFactory.getLogger(MqttGateway.class);
    private static final String TELEMETRY_FILTER = "uav/+/telemetry/+";
    private static final String ACK_FILTER = "uav/+/ack";

    private final MqttLinkProperties props;
    private final TelemetryService telemetry;
    private final ObjectProvider<CommandService> commands;
    private final ObjectMapper json = new ObjectMapper();

    private MqttClient client;

    public MqttGateway(MqttLinkProperties props, TelemetryService telemetry,
                       ObjectProvider<CommandService> commands) {
        this.props = props;
        this.telemetry = telemetry;
        this.commands = commands;
    }

    @PostConstruct
    public void start() throws Exception {
        client = new MqttClient(props.getBrokerUrl(), props.getClientId());
        client.setCallback(this);
        client.connect(MqttTls.options(props));
        client.subscribe(new String[]{TELEMETRY_FILTER, ACK_FILTER},
                new int[]{props.getQos(), props.getQos()});
        log.info("mqtt gateway connected: {} ({}), subscribed {}", props.getBrokerUrl(),
                props.getTlsProtocol(), TELEMETRY_FILTER + " " + ACK_FILTER);
    }

    @PreDestroy
    public void stop() {
        try {
            if (client != null && client.isConnected()) {
                client.disconnect();
            }
            if (client != null) {
                client.close();
            }
        } catch (MqttException e) {
            log.warn("mqtt close failed: {}", e.getMessage());
        }
    }

    public boolean connected() {
        return client != null && client.isConnected();
    }

    /** 下行指令：把已加密的指令密文推到设备主题，设备订阅后解密执行。 */
    public void publishCommand(String deviceId, String commandNo, String commandType,
                               int keyVersion, String cipherB64) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("commandNo", commandNo);
        payload.put("commandType", commandType);
        payload.put("keyVersion", keyVersion);
        payload.put("cipher", cipherB64);
        try {
            byte[] body = json.writeValueAsBytes(payload);
            MqttMessage msg = new MqttMessage(body);
            msg.setQos(props.getQos());
            client.publish("uav/" + deviceId + "/command", msg);
        } catch (Exception e) {
            // 下行失败不影响指令已落库，设备仍可通过 HTTP 拉取通道拿到
            log.warn("mqtt publish command failed {}: {}", commandNo, e.getMessage());
        }
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        String[] parts = topic.split("/");
        if (parts.length < 3 || !"uav".equals(parts[0])) {
            return;
        }
        String deviceId = parts[1];
        byte[] payload = message.getPayload();
        try {
            if ("telemetry".equals(parts[2])) {
                int keyVersion = parseKeyVersion(parts.length > 3 ? parts[3] : "v1");
                telemetry.ingest(deviceId, keyVersion, payload);
            } else if ("ack".equals(parts[2])) {
                JsonNode n = json.readTree(new String(payload, StandardCharsets.UTF_8));
                commands.getObject().ack(n.path("commandNo").asText(), deviceId,
                        n.path("code").asInt(), n.path("msg").asText(""));
            }
        } catch (BizException e) {
            // 校验失败已在上报入口记了链路告警，这里只留日志
            log.warn("mqtt message rejected {}: {} {}", topic, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.warn("mqtt message failed {}: {}", topic, e.getMessage());
        }
    }

    private static int parseKeyVersion(String segment) {
        String s = segment.startsWith("v") ? segment.substring(1) : segment;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    @Override
    public void disconnected(MqttDisconnectResponse response) {
        log.warn("mqtt disconnected: {}", response.getReasonString());
    }

    @Override
    public void mqttErrorOccurred(MqttException exception) {
        log.warn("mqtt error: {}", exception.getMessage());
    }

    @Override
    public void deliveryComplete(IMqttToken token) {
        // 下行指令的送达确认由设备回执体现，这里不需要额外处理
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        log.info("mqtt connect complete (reconnect={}) {}", reconnect, serverURI);
    }

    @Override
    public void authPacketArrived(int reasonCode, MqttProperties properties) {
        // 未启用增强认证
    }
}
