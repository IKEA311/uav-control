package com.dongruan.uav.crypto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 密钥重加密任务。吊销或轮换之后，历史密文要迁到新版本，迁多少、迁到哪儿都记在这。
 */
@Data
@TableName("key_task")
public class KeyTask {

    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String taskNo;
    private String deviceId;
    private Integer fromVersion;
    private Integer toVersion;
    private Long total;
    private Long done;
    private String status;
    private String message;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
