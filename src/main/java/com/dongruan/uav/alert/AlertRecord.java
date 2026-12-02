package com.dongruan.uav.alert;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_record")
public class AlertRecord {

    public static final String OPEN = "OPEN";
    public static final String ACKED = "ACKED";
    public static final String CLOSED = "CLOSED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String alertNo;
    private String deviceId;
    private String ruleCode;
    private String alertType;
    private String level;
    private String message;
    private Double lat;
    private Double lng;
    private Double alt;
    private String status;
    private String autoAction;
    private String handler;
    private String handleComment;
    private LocalDateTime triggeredAt;
    private LocalDateTime handledAt;
}
