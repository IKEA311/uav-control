package com.dongruan.uav.alert;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 规则条件表达式：覆盖实际用到的七类规则条件，以及配错时的失败方式。
 */
class RuleExpressionTest {

    private static Map<String, Object> vars(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("数值比较：alt > 120")
    void numericComparison() {
        RuleExpression e = RuleExpression.parse("alt > 120");
        assertTrue(e.evaluate(vars("alt", 121.0)));
        assertFalse(e.evaluate(vars("alt", 120.0)));
        assertFalse(e.evaluate(vars("alt", 0.0)));
    }

    @Test
    @DisplayName("负数与小数")
    void negativeAndDecimal() {
        assertTrue(RuleExpression.parse("pitch > -3.5").evaluate(vars("pitch", -3.0)));
        assertFalse(RuleExpression.parse("pitch > -3.5").evaluate(vars("pitch", -4.0)));
    }

    @Test
    @DisplayName("字符串相等：zone == \"FORBIDDEN\"")
    void stringEquality() {
        RuleExpression e = RuleExpression.parse("zone == \"FORBIDDEN\"");
        assertTrue(e.evaluate(vars("zone", "FORBIDDEN")));
        assertFalse(e.evaluate(vars("zone", "RESTRICTED")));
    }

    @Test
    @DisplayName("逻辑或与逻辑与")
    void logicalOps() {
        RuleExpression e = RuleExpression.parse("pitch_abs > 35 || roll_abs > 35");
        assertTrue(e.evaluate(vars("pitch_abs", 40.0, "roll_abs", 1.0)));
        assertTrue(e.evaluate(vars("pitch_abs", 1.0, "roll_abs", 40.0)));
        assertFalse(e.evaluate(vars("pitch_abs", 1.0, "roll_abs", 1.0)));

        RuleExpression and = RuleExpression.parse("alt > 100 && batt < 20");
        assertTrue(and.evaluate(vars("alt", 110.0, "batt", 15.0)));
        assertFalse(and.evaluate(vars("alt", 110.0, "batt", 50.0)));
    }

    @Test
    @DisplayName("取反与括号")
    void notAndParentheses() {
        RuleExpression e = RuleExpression.parse("!(alt > 120) && (batt < 20 || batt == 20)");
        assertTrue(e.evaluate(vars("alt", 100.0, "batt", 20.0)));
        assertFalse(e.evaluate(vars("alt", 130.0, "batt", 20.0)));
    }

    @Test
    @DisplayName("布尔变量与布尔字面量")
    void booleans() {
        assertTrue(RuleExpression.parse("in_forbidden == true").evaluate(vars("in_forbidden", true)));
        assertFalse(RuleExpression.parse("in_forbidden == true").evaluate(vars("in_forbidden", false)));
        assertTrue(RuleExpression.parse("in_forbidden != false").evaluate(vars("in_forbidden", true)));
    }

    @Test
    @DisplayName("短路：左侧为假时不求右侧，右侧缺变量不报错")
    void shortCircuit() {
        RuleExpression e = RuleExpression.parse("batt < 0 && alt > 100");
        assertFalse(e.evaluate(vars("batt", 50.0)));
    }

    @Test
    @DisplayName("未知变量直接报错，不做默认值兜底")
    void unknownVariableFails() {
        RuleExpression e = RuleExpression.parse("alt > 120");
        RuleExpression.RuleException ex = assertThrows(RuleExpression.RuleException.class,
                () -> e.evaluate(vars("spd", 1.0)));
        assertTrue(ex.getMessage().contains("未知变量"), ex.getMessage());
    }

    @Test
    @DisplayName("类型不一致直接报错")
    void typeMismatchFails() {
        RuleExpression e = RuleExpression.parse("alt > \"120\"");
        assertThrows(RuleExpression.RuleException.class, () -> e.evaluate(vars("alt", 100.0)));
    }

    @Test
    @DisplayName("缺少比较运算符、括号不匹配、非法字符都报错")
    void syntaxErrors() {
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse("alt"));
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse("(alt > 1"));
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse("alt > 1 1"));
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse("alt ~ 1"));
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse(""));
        assertThrows(RuleExpression.RuleException.class, () -> RuleExpression.parse(null));
    }

    @Test
    @DisplayName("保留原文")
    void sourceKept() {
        assertEquals("alt > 120", RuleExpression.parse("  alt > 120  ").source());
    }
}
