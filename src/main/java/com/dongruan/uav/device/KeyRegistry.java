package com.dongruan.uav.device;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("key_registry")
public class KeyRegistry {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String deviceId;
    private Integer keyVersion;
    private String status;
    private String remark;
    private LocalDateTime createdAt;
}
