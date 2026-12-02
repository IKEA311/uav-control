package com.dongruan.uav.command;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 指令全链路审计：下发、回执、重传、超时、拒绝都记一条，不可改。
 */
@Data
@TableName("command_audit")
public class CommandAudit {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String commandNo;
    private String deviceId;
    private String action;
    private String operator;
    private String detail;
    private LocalDateTime createdAt;
}
