package com.dongruan.uav.airspace;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("airspace_zone")
public class AirspaceZone {

    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String RESTRICTED = "RESTRICTED";
    public static final String ALLOWED = "ALLOWED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String zoneCode;
    private String name;
    private String zoneType;
    private String geojson;
    private Double maxAlt;
    private Double speedLimit;
    private Integer timeStart;
    private Integer timeEnd;
    private Integer version;
    private String status;
    private LocalDateTime createdAt;
}
