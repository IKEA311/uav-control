package com.dongruan.uav.alert;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 规则条件表达式。
 *
 * <p>文法（递归下降，不含算术与函数调用，避免把规则变成任意代码执行入口）：
 * <pre>
 *   or     := and ( '||' and )*
 *   and    := unary ( '&amp;&amp;' unary )*
 *   unary  := '!' unary | primary
 *   primary:= '(' or ')' | comparison | operand
 *   comparison := operand ( '&gt;' | '&gt;=' | '&lt;' | '&lt;=' | '==' | '!=' ) operand
 *   operand:= 数字 | 字符串 | 变量名 | true | false
 * </pre>
 *
 * <p>求值要求变量都已提供：缺变量直接抛 {@link RuleException}，不做默认值兜底。
 * 规则配错时宁可整条规则失效并报错，也不要用默认值悄悄放行。
 */
public final class RuleExpression {

    /** 表达式本身的问题：语法错、未知变量、类型不匹配。 */
    public static class RuleException extends RuntimeException {
        public RuleException(String message) {
            super(message);
        }
    }

    private final Node root;
    private final String source;

    private RuleExpression(Node root, String source) {
        this.root = root;
        this.source = source;
    }

    public static RuleExpression parse(String source) {
        if (source == null || source.isBlank()) {
            throw new RuleException("条件表达式为空");
        }
        Parser p = new Parser(lex(source), source);
        Node node = p.parseOr();
        p.expectEnd();
        return new RuleExpression(node, source.trim());
    }

    public String source() {
        return source;
    }

    public boolean evaluate(Map<String, Object> vars) {
        Object v = root.eval(vars);
        if (v instanceof Boolean b) {
            return b;
        }
        throw new RuleException("表达式结果不是布尔值：" + source);
    }

    // ---------------- 词法 ----------------

    private enum Kind { NUM, STR, IDENT, OP, LPAREN, RPAREN, EOF }

    private record Tok(Kind kind, String text, Object value) {
    }

    private static List<Tok> lex(String s) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(') {
                out.add(new Tok(Kind.LPAREN, "(", null));
                i++;
            } else if (c == ')') {
                out.add(new Tok(Kind.RPAREN, ")", null));
                i++;
            } else if (c == '"' || c == '\'') {
                int end = s.indexOf(c, i + 1);
                if (end < 0) {
                    throw new RuleException("字符串缺少结束引号：" + s);
                }
                out.add(new Tok(Kind.STR, s.substring(i + 1, end), s.substring(i + 1, end)));
                i = end + 1;
            } else if (Character.isDigit(c) || (c == '-' && i + 1 < s.length()
                    && Character.isDigit(s.charAt(i + 1)))) {
                int j = i + 1;
                while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) {
                    j++;
                }
                String num = s.substring(i, j);
                try {
                    out.add(new Tok(Kind.NUM, num, Double.parseDouble(num)));
                } catch (NumberFormatException e) {
                    throw new RuleException("非法数字：" + num);
                }
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j))
                        || s.charAt(j) == '_' || s.charAt(j) == '.')) {
                    j++;
                }
                String id = s.substring(i, j);
                if ("true".equals(id) || "false".equals(id)) {
                    out.add(new Tok(Kind.IDENT, id, Boolean.parseBoolean(id)));
                } else {
                    out.add(new Tok(Kind.IDENT, id, null));
                }
                i = j;
            } else if (s.startsWith("&&", i) || s.startsWith("||", i) || s.startsWith("==", i)
                    || s.startsWith("!=", i) || s.startsWith(">=", i) || s.startsWith("<=", i)) {
                out.add(new Tok(Kind.OP, s.substring(i, i + 2), null));
                i += 2;
            } else if (c == '>' || c == '<' || c == '!') {
                out.add(new Tok(Kind.OP, String.valueOf(c), null));
                i++;
            } else {
                throw new RuleException("无法识别的字符 '" + c + "'：" + s);
            }
        }
        out.add(new Tok(Kind.EOF, "", null));
        return out;
    }

    // ---------------- 语法 ----------------

    private static final class Parser {
        private final List<Tok> toks;
        private final String source;
        private int pos;

        Parser(List<Tok> toks, String source) {
            this.toks = toks;
            this.source = source;
        }

        Tok peek() {
            return toks.get(pos);
        }

        boolean eatOp(String op) {
            Tok t = peek();
            if (t.kind() == Kind.OP && t.text().equals(op)) {
                pos++;
                return true;
            }
            return false;
        }

        void expectEnd() {
            if (peek().kind() != Kind.EOF) {
                throw new RuleException("表达式末尾有多余内容：" + peek().text() + "（" + source + "）");
            }
        }

        Node parseOr() {
            Node left = parseAnd();
            while (eatOp("||")) {
                left = new Or(left, parseAnd());
            }
            return left;
        }

        Node parseAnd() {
            Node left = parseUnary();
            while (eatOp("&&")) {
                left = new And(left, parseUnary());
            }
            return left;
        }

        Node parseUnary() {
            if (eatOp("!")) {
                return new Not(parseUnary());
            }
            return parsePrimary();
        }

        Node parsePrimary() {
            if (peek().kind() == Kind.LPAREN) {
                pos++;
                Node inner = parseOr();
                if (peek().kind() != Kind.RPAREN) {
                    throw new RuleException("括号不匹配（" + source + "）");
                }
                pos++;
                return inner;
            }
            Node left = parseOperand();
            Tok t = peek();
            if (t.kind() == Kind.OP && isComparison(t.text())) {
                pos++;
                return new Cmp(t.text(), left, parseOperand());
            }
            if (left instanceof Const c && c.value instanceof Boolean) {
                return left;
            }
            throw new RuleException("缺少比较运算符（" + source + "）");
        }

        Node parseOperand() {
            Tok t = peek();
            switch (t.kind()) {
                case NUM -> {
                    pos++;
                    return new Const(t.value());
                }
                case STR -> {
                    pos++;
                    return new Const(t.value());
                }
                case IDENT -> {
                    pos++;
                    return t.value() instanceof Boolean b ? new Const(b) : new Var(t.text());
                }
                default -> throw new RuleException("此处应为变量、数字或字符串：" + t.text()
                        + "（" + source + "）");
            }
        }

        private static boolean isComparison(String op) {
            return switch (op) {
                case ">", ">=", "<", "<=", "==", "!=" -> true;
                default -> false;
            };
        }
    }

    // ---------------- 语法树 ----------------

    private interface Node {
        Object eval(Map<String, Object> vars);
    }

    private record Const(Object value) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            return value;
        }
    }

    private record Var(String name) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            if (!vars.containsKey(name)) {
                throw new RuleException("未知变量：" + name);
            }
            return vars.get(name);
        }
    }

    private record Not(Node inner) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            return !bool(inner.eval(vars));
        }
    }

    private record And(Node left, Node right) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            // 短路：左边为假就不求右边，右边若引用了不存在的变量也不会误报
            if (!bool(left.eval(vars))) {
                return false;
            }
            return bool(right.eval(vars));
        }
    }

    private record Or(Node left, Node right) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            if (bool(left.eval(vars))) {
                return true;
            }
            return bool(right.eval(vars));
        }
    }

    private record Cmp(String op, Node left, Node right) implements Node {
        @Override
        public Object eval(Map<String, Object> vars) {
            Object a = left.eval(vars);
            Object b = right.eval(vars);
            if (a instanceof Number na && b instanceof Number nb) {
                int c = Double.compare(na.doubleValue(), nb.doubleValue());
                return switch (op) {
                    case ">" -> c > 0;
                    case ">=" -> c >= 0;
                    case "<" -> c < 0;
                    case "<=" -> c <= 0;
                    case "==" -> c == 0;
                    default -> c != 0;
                };
            }
            if (a instanceof String sa && b instanceof String sb) {
                int c = sa.compareTo(sb);
                return switch (op) {
                    case ">" -> c > 0;
                    case ">=" -> c >= 0;
                    case "<" -> c < 0;
                    case "<=" -> c <= 0;
                    case "==" -> c == 0;
                    default -> c != 0;
                };
            }
            if (a instanceof Boolean ba && b instanceof Boolean bb) {
                return switch (op) {
                    case "==" -> ba.equals(bb);
                    case "!=" -> !ba.equals(bb);
                    default -> throw new RuleException("布尔值不支持比较运算符 " + op);
                };
            }
            throw new RuleException("比较两侧类型不一致：" + a + " " + op + " " + b);
        }
    }

    private static boolean bool(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        throw new RuleException("逻辑运算两侧必须是布尔值，实际为：" + v);
    }
}
