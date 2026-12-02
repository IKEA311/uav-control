package com.dongruan.uav.flightplan;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("flight_plan_approval")
public class FlightPlanApproval {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long planId;
    private String step;
    private String action;
    private String operator;
    private String comment;
    private LocalDateTime createdAt;
}
