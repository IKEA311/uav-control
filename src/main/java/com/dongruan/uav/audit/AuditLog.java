package com.dongruan.uav.audit;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 统一审计记录。只增不改，没有任何更新与删除接口。
 */
@Data
@TableName("audit_log")
public class AuditLog {

    public static final String LOGIN = "LOGIN";
    public static final String OPERATION = "OPERATION";
    public static final String COMMAND = "COMMAND";
    public static final String DECRYPT = "DECRYPT";
    public static final String EXPORT = "EXPORT";

    public static final String SUCCESS = "SUCCESS";
    public static final String FAIL = "FAIL";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String logNo;
    private String category;
    private String action;
    private String operator;
    private String target;
    private String detail;
    private String ip;
    private String result;
    private Long costMs;
    private LocalDateTime createdAt;
}
