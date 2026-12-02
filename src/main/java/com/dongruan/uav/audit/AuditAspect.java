package com.dongruan.uav.audit;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 审计切面。拦 {@link Audited} 标注的方法，成功失败都记一条。
 *
 * <p>只记「谁、对什么、做了什么、成没成、花了多久、从哪来」，
 * 不记请求体——业务对象里可能有身份证号、手机号这类字段，落进审计日志等于换个地方泄露。
 */
@Aspect
@Component
public class AuditAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditAspect.class);

    private final AuditService audit;

    public AuditAspect(AuditService audit) {
        this.audit = audit;
    }

    @Around("@annotation(audited)")
    public Object around(ProceedingJoinPoint pjp, Audited audited) throws Throwable {
        long t0 = System.currentTimeMillis();
        String operator = currentUser();
        String target = target(pjp);
        try {
            Object result = pjp.proceed();
            audit.record(audited.category(), audited.action(), operator, target,
                    "执行成功", ip(), AuditLog.SUCCESS, System.currentTimeMillis() - t0);
            return result;
        } catch (Throwable e) {
            audit.record(audited.category(), audited.action(), operator, target,
                    "执行失败：" + e.getMessage(), ip(), AuditLog.FAIL, System.currentTimeMillis() - t0);
            log.debug("audited method failed {}: {}", audited.action(), e.getMessage());
            throw e;
        }
    }

    private String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null || a.getPrincipal() == null ? "anonymous" : String.valueOf(a.getPrincipal());
    }

    /**
     * 目标取第一个字符串参数（通常是设备号、计划号），没有就退回方法签名。
     */
    private String target(ProceedingJoinPoint pjp) {
        for (Object arg : pjp.getArgs()) {
            if (arg instanceof String s && !s.isBlank() && s.length() <= 64) {
                return s;
            }
            if (arg instanceof Number n) {
                return String.valueOf(n);
            }
            String fromBean = beanId(arg);
            if (fromBean != null) {
                return fromBean;
            }
        }
        return pjp.getSignature().getDeclaringType().getSimpleName()
                + "." + pjp.getSignature().getName();
    }

    /**
     * 请求体是对象时，优先取业务主键（设备号 / 计划号 / id），
     * 比记一个「DeviceController.create」有用得多。
     */
    private String beanId(Object arg) {
        if (arg == null) {
            return null;
        }
        for (String getter : new String[]{"getDeviceId", "getPlanNo", "getCommandNo", "getId"}) {
            try {
                Object v = arg.getClass().getMethod(getter).invoke(arg);
                if (v != null && !String.valueOf(v).isBlank()) {
                    return String.valueOf(v);
                }
            } catch (ReflectiveOperationException ignored) {
                // 没有这个 getter 就试下一个
            }
        }
        return null;
    }

    private String ip() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return null;
        }
        HttpServletRequest req = attrs.getRequest();
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            return fwd.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}
