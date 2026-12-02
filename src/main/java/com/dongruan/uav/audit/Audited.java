package com.dongruan.uav.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要自动记审计的业务方法。切面会记录操作人、目标、结果、耗时与来源 IP。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Audited {

    /** 审计类别，默认业务操作。 */
    String category() default AuditLog.OPERATION;

    /** 动作名，写清楚做了什么，例如「设备新增」「计划放行」。 */
    String action();
}
