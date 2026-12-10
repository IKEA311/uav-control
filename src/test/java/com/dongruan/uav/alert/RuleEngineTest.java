package com.dongruan.uav.alert;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 规则引擎的分档解析与适用对象匹配。数据库相关的发布、启停由集成测试覆盖，
 * 这里只验证不依赖库的纯逻辑。
 */
class RuleEngineTest {

    private final RuleEngine engine = new RuleEngine(null);

    private static AlertRuleVersion version(String applyTo, String expr) {
        AlertRuleVersion v = new AlertRuleVersion();
        v.setId(1L);
        v.setRuleCode("R_TEST");
        v.setRuleVersion(1);
        v.setApplyTo(applyTo);
        v.setConditionExpr(expr);
        v.setEnabled(1);
        return v;
    }

    private static Map<String, Object> vars(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("单分档：条件、级别与动作")
    void singleClause() {
        var m = engine.match(version("ALL", "alt > 120 => MAJOR:NOTIFY"),
                vars("alt", 130.0)).orElseThrow();
        assertEquals("MAJOR", m.level());
        assertEquals("NOTIFY", m.action());
        assertEquals("alt > 120", m.condition());
    }

    @Test
    @DisplayName("多分档按顺序取第一个命中的")
    void firstMatchWins() {
        AlertRuleVersion v = version("ALL", "batt < 10 => CRITICAL:RTL; batt < 20 => MAJOR:NOTIFY");
        var critical = engine.match(v, vars("batt", 5.0)).orElseThrow();
        assertEquals("CRITICAL", critical.level());
        assertEquals("RTL", critical.action());

        var major = engine.match(v, vars("batt", 15.0)).orElseThrow();
        assertEquals("MAJOR", major.level());
        assertEquals("NOTIFY", major.action());

        assertTrue(engine.match(v, vars("batt", 50.0)).isEmpty());
    }

    @Test
    @DisplayName("省略动作时缺省为 NOTIFY")
    void defaultAction() {
        var m = engine.match(version("ALL", "spd > 15 => MINOR"), vars("spd", 20.0)).orElseThrow();
        assertEquals("MINOR", m.level());
        assertEquals("NOTIFY", m.action());
    }

    @Test
    @DisplayName("条件求值出错时按不命中处理，不抛异常")
    void brokenConditionIsNotAMatch() {
        assertTrue(engine.match(version("ALL", "alt > 120 => MAJOR:NOTIFY"), vars("spd", 1.0)).isEmpty());
    }

    @Test
    @DisplayName("分档写错直接拒绝")
    void malformedClauses() {
        assertThrows(RuleExpression.RuleException.class, () -> RuleEngine.parseClauses("alt > 120"));
        assertThrows(RuleExpression.RuleException.class, () -> RuleEngine.parseClauses("alt > 120 => "));
        assertThrows(RuleExpression.RuleException.class, () -> RuleEngine.parseClauses(""));
        assertThrows(RuleExpression.RuleException.class, () -> RuleEngine.parseClauses(null));
    }

    @Test
    @DisplayName("适用对象：ALL 与空值都表示不限")
    void applyToAll() {
        assertTrue(engine.appliesTo(version("ALL", "alt > 1 => MINOR"), Map.of("model", "M30T")));
        assertTrue(engine.appliesTo(version(null, "alt > 1 => MINOR"), Map.of()));
        assertTrue(engine.appliesTo(version("  ", "alt > 1 => MINOR"), Map.of()));
    }

    @Test
    @DisplayName("适用对象：多个条件是 AND 关系，忽略大小写")
    void applyToAnd() {
        AlertRuleVersion v = version("model=M30T,category=小型", "alt > 1 => MINOR");
        assertTrue(engine.appliesTo(v, Map.of("model", "m30t", "category", "小型")));
        assertFalse(engine.appliesTo(v, Map.of("model", "M350 RTK", "category", "小型")));
        assertFalse(engine.appliesTo(v, Map.of("model", "M30T", "category", "轻型")));
        assertFalse(engine.appliesTo(v, null));
    }

    @Test
    @DisplayName("适用对象格式错直接报错")
    void applyToMalformed() {
        assertThrows(RuleExpression.RuleException.class,
                () -> engine.appliesTo(version("M30T", "alt > 1 => MINOR"), Map.of("model", "M30T")));
    }

    @Test
    @DisplayName("七类规则的初始条件都能解析")
    void seededExpressionsParse() {
        List<String> seeded = List.of(
                "zone == \"FORBIDDEN\" => CRITICAL:RTL",
                "alt > 120 => MAJOR:NOTIFY",
                "spd > 15 => MINOR:NOTIFY",
                "batt < 10 => CRITICAL:RTL; batt < 20 => MAJOR:NOTIFY",
                "silent_sec > 30 => MAJOR:NOTIFY",
                "pitch_abs > 35 || roll_abs > 35 => MINOR:NOTIFY",
                "link_state == \"CRYPTO_ERROR\" => CRITICAL:NOTIFY");
        for (String s : seeded) {
            assertFalse(RuleEngine.parseClauses(s).isEmpty(), s);
        }
    }
}
