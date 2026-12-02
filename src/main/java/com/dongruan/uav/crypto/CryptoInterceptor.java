package com.dongruan.uav.crypto;

import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.Map;

/**
 * MyBatis 插件：写库前加密实体上的 @EncryptedField，查库后解密。
 * 业务代码完全不用感知加解密，只写普通 String 字段。
 */
@Intercepts({
        @Signature(type = Executor.class, method = "update",
                args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
                        CacheKey.class, BoundSql.class})
})
@Component
public class CryptoInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(CryptoInterceptor.class);

    private final FieldCipher cipher;

    public CryptoInterceptor(FieldCipher cipher) {
        this.cipher = cipher;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        Object[] args = invocation.getArgs();
        log.debug("[crypto] enter {} args={}", invocation.getMethod().getName(), args.length);
        if (args.length > 1) {
            walk(args[1], true);
        }
        Object result = invocation.proceed();
        log.debug("[crypto] {} args={} result={} size={}",
                invocation.getMethod().getName(), args.length,
                result == null ? "null" : result.getClass().getName(),
                result instanceof java.util.Collection<?> c ? c.size() : -1);
        walk(result, false);
        return result;
    }

    private void walk(Object o, boolean encrypt) {
        if (o == null) {
            return;
        }
        if (o instanceof Collection<?> c) {
            for (Object e : c) {
                walk(e, encrypt);
            }
            return;
        }
        if (o.getClass().isArray()) {
            int len = Array.getLength(o);
            for (int i = 0; i < len; i++) {
                walk(Array.get(o, i), encrypt);
            }
            return;
        }
        if (o instanceof Map<?, ?> m) {
            for (Object v : m.values()) {
                walk(v, encrypt);
            }
            return;
        }
        if (o instanceof com.baomidou.mybatisplus.core.metadata.IPage<?> page) {
            walk(page.getRecords(), encrypt);
            return;
        }
        if (!o.getClass().getName().startsWith("com.dongruan.uav")) {
            return;
        }
        cipher.apply(o, encrypt);
    }
}
