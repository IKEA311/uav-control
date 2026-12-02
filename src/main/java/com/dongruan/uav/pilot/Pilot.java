package com.dongruan.uav.pilot;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("pilot")
public class Pilot {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String licenseNo;
    private String licenseLevel;
    private LocalDate expireDate;
    private String allowedModels;
    private String phone;
    private String status;
    private LocalDateTime createdAt;
}
