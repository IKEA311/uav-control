package com.dongruan.uav.command;

import java.util.Arrays;
import java.util.List;

/**
 * 八类遥控指令，以及每类指令允许的前置设备状态。
 * 状态机校验放在服务端执行，前端绕不过去；非法转换直接拒绝并留审计。
 */
public enum CommandType {

    TAKEOFF("起飞", "IN_STORE,READY", "FLYING"),
    HOVER("悬停", "FLYING", null),
    ROUTE_UPLOAD("航线上传", "IN_STORE,READY", null),
    RETURN("返航", "FLYING", null),
    LAND("降落", "FLYING", "READY"),
    LOCK("锁定", "IN_STORE,READY,FLYING", "LOCKED"),
    UNLOCK("解锁", "LOCKED", "IN_STORE"),
    PARAM_SET("参数下发", "IN_STORE,READY,FLYING", null);

    private final String label;
    private final List<String> allowedFrom;
    private final String nextStatus;

    CommandType(String label, String allowedFrom, String nextStatus) {
        this.label = label;
        this.allowedFrom = Arrays.asList(allowedFrom.split(","));
        this.nextStatus = nextStatus;
    }

    public String label() {
        return label;
    }

    /**
     * 执行成功后设备应迁移到的状态；null 表示不改状态。
     */
    public String nextStatus() {
        return nextStatus;
    }

    /**
     * 返回拒绝原因，null 表示允许执行。
     */
    public String rejectReason(String status) {
        String s = (status == null || status.isBlank()) ? "IN_STORE" : status;
        if ("DISABLED".equals(s)) {
            return "设备已停用，不接受任何遥控指令";
        }
        if (!allowedFrom.contains(s)) {
            return "当前状态 " + s + " 不允许执行「" + label + "」，允许的前置状态：" + String.join("/", allowedFrom);
        }
        return null;
    }

    public static CommandType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new com.dongruan.uav.common.BizException("指令类型不能为空");
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new com.dongruan.uav.common.BizException("不支持的指令类型：" + raw);
        }
    }
}
