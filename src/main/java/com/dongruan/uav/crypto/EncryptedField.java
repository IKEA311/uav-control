package com.dongruan.uav.crypto;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记需要透明加解密的字段。
 * indexField 指定对应的 HMAC 盲索引列，写入时自动填充，供等值查询使用。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface EncryptedField {
    String indexField() default "";
}
