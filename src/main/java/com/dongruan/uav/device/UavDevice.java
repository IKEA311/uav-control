package com.dongruan.uav.device;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.dongruan.uav.crypto.EncryptedField;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("uav_device")
public class UavDevice {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String deviceId;
    private String model;
    private String category;
    private String ownerName;

    @EncryptedField(indexField = "ownerIdCardIdx")
    private String ownerIdCard;
    private String ownerIdCardIdx;

    @EncryptedField(indexField = "ownerPhoneIdx")
    private String ownerPhone;
    private String ownerPhoneIdx;

    private String status;
    private LocalDateTime createdAt;
}
