package com.dongruan.uav.alert;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_rule")
public class AlertRule {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String ruleCode;
    private String name;
    private String alertType;
    private String level;
    private Double threshold;
    private Integer enabled;
    private String autoAction;
    private LocalDateTime createdAt;
}
