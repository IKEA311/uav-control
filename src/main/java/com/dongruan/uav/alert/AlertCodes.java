package com.dongruan.uav.alert;

/**
 * 七类告警规则的编码，与 alert_rule.rule_code 对应。
 */
public final class AlertCodes {

    public static final String GEOFENCE = "R_GEOFENCE";
    public static final String HIGH_ALT = "R_HIGH_ALT";
    public static final String OVER_SPEED = "R_OVER_SPEED";
    public static final String LOW_BATTERY = "R_LOW_BATTERY";
    public static final String LOST_LINK = "R_LOST_LINK";
    public static final String ATTITUDE = "R_ATTITUDE";
    public static final String CRYPTO = "R_CRYPTO";

    private AlertCodes() {
    }
}
