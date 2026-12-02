package com.dongruan.uav.flightlog;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 飞行日志。只增不改：写入后任何修改都会破坏哈希链。
 */
@Data
@TableName("flight_log")
public class FlightLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String logNo;
    private Long seq;
    private Long ts;
    private String deviceId;
    private String eventType;
    private String content;
    private String prevHash;
    private String currHash;
    private LocalDateTime createdAt;
}
