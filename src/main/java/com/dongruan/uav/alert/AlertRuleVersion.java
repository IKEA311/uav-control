package com.dongruan.uav.alert;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 规则版本。法规条款拆成「适用对象、判定条件、处置动作」三段存表，
 * 每次调整只新增一个版本，旧版本保留生效区间，便于追溯「当时按哪一版判的」。
 */
@Data
@TableName("alert_rule_version")
public class AlertRuleVersion {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String ruleCode;
    private Integer ruleVersion;

    /** 适用对象：ALL，或逗号分隔的 key=value（model / category / status） */
    private String applyTo;

    /**
     * 判定条件。多个分档用分号分隔，每段形如 {@code 条件 => 级别:动作}，
     * 例如 {@code batt < 10 => CRITICAL:RTL; batt < 20 => MAJOR:NOTIFY}，按顺序取第一个命中的分档。
     */
    private String conditionExpr;

    private Integer enabled;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private String remark;
    private LocalDateTime createdAt;
}
