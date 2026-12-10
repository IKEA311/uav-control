package com.dongruan.uav.sim;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "sim")
public class SimProperties {
    private boolean enabled = false;
    private int devices = 0;
    private String target = "http://localhost:8080";
    private int keyVersion = 1;
    /** 混沌模式：故意制造超高、超速、低电量、姿态异常和闯入禁飞区的数据，用于演示告警 */
    private boolean chaos = false;
    /** 故障注入：每台设备固定使用同一个 Nonce，用于演示服务端的 Nonce 复用检测（4017） */
    private boolean reuseNonce = false;
}
