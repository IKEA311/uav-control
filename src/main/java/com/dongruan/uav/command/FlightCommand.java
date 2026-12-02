package com.dongruan.uav.command;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 遥控指令。cipher 是完整密文报文，明文 payload 不落库。
 */
@Data
@TableName("flight_command")
public class FlightCommand {

    public static final String SENT = "SENT";
    public static final String ACKED = "ACKED";
    public static final String FAILED = "FAILED";
    public static final String TIMEOUT = "TIMEOUT";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String commandNo;
    private String deviceId;
    private String commandType;
    private Long seq;
    private Long ts;
    private Integer keyVersion;
    private String cipher;
    private String status;
    private String issuedBy;
    private LocalDateTime issuedAt;
    private LocalDateTime sentAt;
    private LocalDateTime ackAt;
    private Integer ackCode;
    private String ackMsg;
    private Integer retryCount;
    private String idemKey;
}
