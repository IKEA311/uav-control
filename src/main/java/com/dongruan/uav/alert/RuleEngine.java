package com.dongruan.uav.alert;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 规则引擎：按「适用对象、判定条件、处置动作」三段执行规则版本。
 *
 * <p>生效版本的选取规则：同一 rule_code 下，enabled=1 且当前时间落在
 * [effective_from, effective_to) 区间内的版本里，版本号最大的那个。
 * 旧版本在发布新版本时被盖上 effective_to，不会被物理删除，历史判定可追溯。
 *
 * <p>生效版本有 60 秒本地缓存：100 台 1 Hz 上报时，每条报文要问五类规则，
 * 不缓存就是每秒 500 次查询。发布或启停规则会立即清缓存。
 */
@Service
public class RuleEngine {

    private static final Logger log = LoggerFactory.getLogger(RuleEngine.class);
    private static final long CACHE_MS = 60_000L;
    /** 查不到生效版本时只缓存 5 秒：定时任务可能先于种子数据跑起来，不能把「没有」缓存太久。 */
    private static final long ABSENT_CACHE_MS = 5_000L;

    /** 命中的分档：级别、处置动作、命中的条件原文。 */
    public record Match(String level, String action, String condition) {
    }

    private record Cached(AlertRuleVersion version, List<Clause> clauses, long at) {
    }

    private record Clause(RuleExpression expr, String level, String action, String raw) {
    }

    private final AlertRuleVersionMapper versionMapper;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public RuleEngine(AlertRuleVersionMapper versionMapper) {
        this.versionMapper = versionMapper;
    }

    // ---------------- 生效版本 ----------------

    /**
     * 当前生效的规则版本，没有则返回 null（视为该规则停用）。
     */
    public AlertRuleVersion effective(String ruleCode) {
        Cached c = cache.get(ruleCode);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < (c.version() == null ? ABSENT_CACHE_MS : CACHE_MS)) {
            return c.version();
        }
        LocalDateTime t = LocalDateTime.now();
        AlertRuleVersion v = versionMapper.selectOne(new LambdaQueryWrapper<AlertRuleVersion>()
                .eq(AlertRuleVersion::getRuleCode, ruleCode)
                .eq(AlertRuleVersion::getEnabled, 1)
                .le(AlertRuleVersion::getEffectiveFrom, t)
                .and(q -> q.isNull(AlertRuleVersion::getEffectiveTo)
                        .or().gt(AlertRuleVersion::getEffectiveTo, t))
                .orderByDesc(AlertRuleVersion::getRuleVersion)
                .last("limit 1"));
        cache.put(ruleCode, new Cached(v, v == null ? List.of() : safeParse(v), now));
        return v;
    }

    /** 库里的条件写坏了也不能拖垮遥测主链路：记日志，按「无分档」处理。 */
    private static List<Clause> safeParse(AlertRuleVersion v) {
        try {
            return parseClauses(v.getConditionExpr());
        } catch (RuleExpression.RuleException e) {
            log.error("规则 {} v{} 条件无法解析：{}", v.getRuleCode(), v.getRuleVersion(), e.getMessage());
            return List.of();
        }
    }

    /** 规则当前是否启用。 */
    public boolean enabled(String ruleCode) {
        return effective(ruleCode) != null;
    }

    public List<AlertRuleVersion> history(String ruleCode) {
        return versionMapper.selectList(new LambdaQueryWrapper<AlertRuleVersion>()
                .eq(AlertRuleVersion::getRuleCode, ruleCode)
                .orderByDesc(AlertRuleVersion::getRuleVersion));
    }

    // ---------------- 适用对象 ----------------

    /**
     * 适用对象匹配。apply_to 为 ALL 或空表示不限；否则是逗号分隔的 key=value，
     * 全部满足才算适用（AND 语义，避免「或」把规则面放得过宽）。
     */
    public boolean appliesTo(AlertRuleVersion v, Map<String, String> deviceAttrs) {
        String applyTo = v.getApplyTo();
        if (applyTo == null || applyTo.isBlank() || "ALL".equalsIgnoreCase(applyTo.trim())) {
            return true;
        }
        for (String part : applyTo.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            int eq = p.indexOf('=');
            if (eq <= 0) {
                throw new RuleExpression.RuleException("适用对象格式应为 key=value：" + p);
            }
            String key = p.substring(0, eq).trim();
            String want = p.substring(eq + 1).trim();
            String actual = deviceAttrs == null ? null : deviceAttrs.get(key);
            if (!want.equalsIgnoreCase(actual)) {
                return false;
            }
        }
        return true;
    }

    // ---------------- 判定 ----------------

    /**
     * 按分档顺序求值，返回第一个命中的分档；一个都不命中返回空。
     * 表达式本身出错时记日志并当作不命中——规则配错不能拖垮遥测主链路。
     */
    public Optional<Match> match(AlertRuleVersion v, Map<String, Object> vars) {
        Cached c = cache.get(v.getRuleCode());
        List<Clause> clauses = (c != null && c.version() != null && c.version().getId().equals(v.getId()))
                ? c.clauses()
                : safeParse(v);
        for (Clause clause : clauses) {
            try {
                if (clause.expr().evaluate(vars)) {
                    return Optional.of(new Match(clause.level(), clause.action(), clause.raw()));
                }
            } catch (RuleExpression.RuleException e) {
                log.error("规则 {} v{} 条件求值失败：{}", v.getRuleCode(), v.getRuleVersion(), e.getMessage());
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * 解析分档表达式：{@code 条件 => 级别:动作; 条件2 => 级别2:动作2}。
     * 动作可省略，缺省为 NOTIFY。
     */
    static List<Clause> parseClauses(String spec) {
        if (spec == null || spec.isBlank()) {
            throw new RuleExpression.RuleException("条件表达式为空");
        }
        List<Clause> out = new ArrayList<>();
        for (String seg : spec.split(";")) {
            String s = seg.trim();
            if (s.isEmpty()) {
                continue;
            }
            int arrow = s.indexOf("=>");
            if (arrow < 0) {
                throw new RuleExpression.RuleException("分档缺少 => 级别:动作：" + s);
            }
            String cond = s.substring(0, arrow).trim();
            String right = s.substring(arrow + 2).trim();
            int colon = right.indexOf(':');
            String level = colon < 0 ? right : right.substring(0, colon).trim();
            String action = colon < 0 ? "NOTIFY" : right.substring(colon + 1).trim();
            if (level.isEmpty()) {
                throw new RuleExpression.RuleException("分档缺少级别：" + s);
            }
            out.add(new Clause(RuleExpression.parse(cond), level,
                    action.isEmpty() ? "NOTIFY" : action, cond));
        }
        if (out.isEmpty()) {
            throw new RuleExpression.RuleException("条件表达式为空");
        }
        return out;
    }

    // ---------------- 发布与启停 ----------------

    /**
     * 发布新版本：旧版本盖上失效时间，新版本从 effectiveFrom 起生效。
     * 发布前先解析一遍条件，语法错直接拒绝，不让坏规则进库。
     */
    public AlertRuleVersion publish(String ruleCode, String applyTo, String conditionExpr,
                                    String remark, LocalDateTime effectiveFrom) {
        parseClauses(conditionExpr);
        List<AlertRuleVersion> all = history(ruleCode);
        int next = all.isEmpty() ? 1 : all.get(0).getRuleVersion() + 1;
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime from = effectiveFrom == null ? now : effectiveFrom;

        for (AlertRuleVersion old : all) {
            if (old.getEffectiveTo() == null && old.getEnabled() != null && old.getEnabled() == 1) {
                old.setEffectiveTo(from);
                versionMapper.updateById(old);
            }
        }

        AlertRuleVersion v = new AlertRuleVersion();
        v.setRuleCode(ruleCode);
        v.setRuleVersion(next);
        v.setApplyTo(applyTo == null || applyTo.isBlank() ? "ALL" : applyTo.trim());
        v.setConditionExpr(conditionExpr.trim());
        v.setEnabled(1);
        v.setEffectiveFrom(from);
        v.setRemark(remark);
        v.setCreatedAt(now);
        versionMapper.insert(v);
        cache.remove(ruleCode);
        log.info("rule {} published v{} applyTo={} cond={}", ruleCode, next, v.getApplyTo(), v.getConditionExpr());
        return v;
    }

    /**
     * 启停当前生效版本。停用后该规则不再产生告警，重新启用恢复原条件。
     */
    public void toggle(String ruleCode, boolean on) {
        AlertRuleVersion v = effective(ruleCode);
        if (v == null) {
            List<AlertRuleVersion> all = history(ruleCode);
            if (all.isEmpty()) {
                throw new BizException(404, "规则不存在：" + ruleCode);
            }
            v = all.get(0);
        }
        v.setEnabled(on ? 1 : 0);
        v.setRemark((on ? "启用" : "停用") + "（" + LocalDateTime.now() + "）");
        versionMapper.updateById(v);
        cache.remove(ruleCode);
        log.info("rule {} v{} {}", ruleCode, v.getRuleVersion(), on ? "enabled" : "disabled");
    }

    /** 发布或启停后清缓存，供外部在批量操作后调用。 */
    public void evict(String ruleCode) {
        cache.remove(ruleCode);
    }
}
