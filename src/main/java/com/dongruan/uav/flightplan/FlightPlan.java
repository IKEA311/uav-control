package com.dongruan.uav.flightplan;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("flight_plan")
public class FlightPlan {

    public static final String DRAFT = "DRAFT";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String DEPT_APPROVED = "DEPT_APPROVED";
    public static final String RELEASED = "RELEASED";
    public static final String REJECTED = "REJECTED";
    public static final String CANCELLED = "CANCELLED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String planNo;
    private String deviceId;
    private String pilotName;
    private String pilotLicense;
    private Double takeoffLat;
    private Double takeoffLng;
    private String routeGeojson;
    private Long startTime;
    private Long endTime;
    private Double maxAlt;
    private String taskType;
    private String payload;
    private String status;
    private String checkReport;
    private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
