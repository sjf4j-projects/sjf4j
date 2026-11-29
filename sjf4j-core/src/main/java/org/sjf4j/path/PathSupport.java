package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.node.NodeWalker;

/**
 * Direct evaluation of statically known filter member and index paths.
 *
 * <p>Generated navigators provide precomputed path segments, avoiding
 * runtime JSONPath parsing and FilterExpr interpretation. Object and array access
 * retain the same present-null versus absent semantics as JSONPath.</p>
 */
public final class PathSupport {
    private PathSupport() {
    }

    /** The same singleton used by runtime FilterExpr for an absent path. */
    public static Object missing() {
        return FilterExpr.PathExpr.NOTHING;
    }

    public static Object value(Object current, String[] members, NodeWalker.Access access) {
        Object node = current;
        for (String member : members) {
            if (node == null || !JsonType.of(node).isObject()) {
                return FilterExpr.PathExpr.NOTHING;
            }
            NodeWalker.getAccessInObject(node, member, access);
            if (!access.present) return FilterExpr.PathExpr.NOTHING;
            node = access.node;
        }
        return node;
    }

    /**
     * Reads a precompiled path of String member names and Integer indexes.
     * The selector array is emitted once per filter, never parsed per candidate.
     * Missing and present-null remain distinct, including negative indexes.
     */
    public static Object indexedValue(Object current, Object[] selectors,
                                      int start, NodeWalker.Access access) {
        Object node = current;
        for (int i = start; i < selectors.length; i++) {
            if (node == null) return FilterExpr.PathExpr.NOTHING;
            Object selector = selectors[i];
            JsonType type = JsonType.of(node);
            if (selector instanceof String) {
                if (!type.isObject()) return FilterExpr.PathExpr.NOTHING;
                NodeWalker.getAccessInObject(node, (String) selector, access);
            } else {
                if (!type.isArray()) return FilterExpr.PathExpr.NOTHING;
                NodeWalker.getAccessInArray(node, (Integer) selector, access);
            }
            if (!access.present) return FilterExpr.PathExpr.NOTHING;
            node = access.node;
        }
        return node;
    }

    /** A path predicate tests presence, including values null, false and zero. */
    public static boolean exists(Object current, String[] members, NodeWalker.Access access) {
        return members.length == 0 || value(current, members, access) != FilterExpr.PathExpr.NOTHING;
    }

    // A non-null logical scalar with a null encoding is not a JSON null
    // in path comparison. Preserve the declared shape without allocating a
    // wrapper for ordinary values or consulting TypeRegistry.
    private enum EncodedNull {
        STRING, NUMBER, BOOLEAN
    }

    /** Used only by compiled scalar codec comparisons. */
    public static Object encodedScalar(Object raw, JsonType type) {
        if (raw != null) return raw;
        switch (type) {
            case STRING: return EncodedNull.STRING;
            case NUMBER: return EncodedNull.NUMBER;
            case BOOLEAN: return EncodedNull.BOOLEAN;
            default: throw new IllegalArgumentException("not a scalar codec shape: " + type);
        }
    }

    /**
     * Compares projected scalar operands, preserving the difference between
     * a null node, a missing path and a scalar codec's null encoding.
     * Runtime FilterExpr.compare is unchanged.
     */
    public static boolean compareEncoded(FilterExpr.Op op, Object left, Object right) {
        if (!(left instanceof EncodedNull) && !(right instanceof EncodedNull)) {
            return FilterExpr.compare(op, left, right);
        }
        if (left == missing() || right == missing()) {
            return FilterExpr.compare(op, left, right);
        }
        switch (op) {
            case EQ: return encodedNullEquals(left, right);
            case NE: return !encodedNullEquals(left, right);
            case IN:
            case NIN:
                boolean found = !(right instanceof EncodedNull)
                        && JsonType.of(right).isArray()
                        && Nodes.anyMatchInArray(right, (i, value) -> encodedNullEquals(left, value));
                return op == FilterExpr.Op.IN ? found : !found;
            default:
                // Null encodings cannot participate in ordering or regex matching.
                return false;
        }
    }

    private static boolean encodedNullEquals(Object left, Object right) {
        if (left == right) return true;
        if (left == null || right == null || left == missing() || right == missing()) return false;
        if (left instanceof EncodedNull && right instanceof EncodedNull) return false;
        EncodedNull encoded = (EncodedNull) (left instanceof EncodedNull ? left : right);
        Object other = left instanceof EncodedNull ? right : left;
        // The other operand may come from a genuinely dynamic Runtime path.
        switch (encoded) {
            case STRING: return JsonType.of(other) == JsonType.STRING && Nodes.toString(other) == null;
            case NUMBER: return JsonType.of(other) == JsonType.NUMBER && Nodes.toNumber(other) == null;
            case BOOLEAN: return JsonType.of(other) == JsonType.BOOLEAN && Nodes.toBoolean(other) == null;
            default: throw new AssertionError(encoded);
        }
    }

    // RFC 9535 sections 2.4.6 and 2.4.7: invalid I-Regexp patterns yield LogicalFalse.
    // Cache that result for invalid literals without a null check on the matching path.
    // RegexRejectedException is not a syntax error and must propagate.
    private static final Regex NEVER_MATCH = new Regex() {
        @Override public boolean matches(String input) { return false; }
        @Override public boolean find(String input) { return false; }
    };

    /** Compiles an RFC 9535 function pattern; invalid patterns never match. */
    public static Regex compileRegex(RegexEngine engine, String expression) {
        try {
            return engine.create(expression);
        } catch (RegexCompileException invalidPattern) {
            // Invalid or unsupported expressions do not match; security rejections propagate.
            return NEVER_MATCH;
        }
    }

    // RFC 9535: either non-string argument yields LogicalFalse.
    public static boolean match(Object target, Object argument, RegexEngine engine) {
        if (JsonType.of(target) != JsonType.STRING ||
                JsonType.of(argument) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        String pattern = Nodes.toString(argument);
        return text != null && pattern != null && compileRegex(engine, pattern).matches(text);
    }

    public static boolean search(Object target, Object argument, RegexEngine engine) {
        if (JsonType.of(target) != JsonType.STRING ||
                JsonType.of(argument) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        String pattern = Nodes.toString(argument);
        return text != null && pattern != null && compileRegex(engine, pattern).find(text);
    }

    public static boolean match(Object target, Regex compiled) {
        if (JsonType.of(target) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        return text != null && compiled.matches(text);
    }

    public static boolean search(Object target, Regex compiled) {
        if (JsonType.of(target) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        return text != null && compiled.find(text);
    }
}
