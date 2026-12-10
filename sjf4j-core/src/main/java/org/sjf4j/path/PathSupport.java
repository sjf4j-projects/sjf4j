package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.Nodes;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.node.NodeWalker;


/**
 * Shared path operations for generated navigators.
 *
 * <p>Generated navigators provide precomputed path segments, avoiding
 * runtime JSONPath parsing and FilterExpr interpretation. Filter access retains
 * present-null versus absent.</p>
 */
public final class PathSupport {
    private PathSupport() {
    }

    /** The same singleton used by runtime FilterExpr for an absent path. */
    public static Object missing() {
        return FilterExpr.PathExpr.NOTHING;
    }

    public static Object value(Object current, String[] members, NodeWalker.Access access) {
        return _value(current, members, access, false);
    }

    /** Reads a filter operand, projecting only the final member. */
    public static Object valueRaw(Object current, String[] members, NodeWalker.Access access) {
        return _value(current, members, access, true);
    }

    private static Object _value(Object current, String[] members, NodeWalker.Access access, boolean project) {
        Object node = current;
        int end = project ? members.length - 1 : members.length;
        for (int i = 0; i < end; i++) {
            String member = members[i];
            NodeWalker.tryAccessForGetInObject(node, member, access);
            if (!access.present) return FilterExpr.PathExpr.NOTHING;
            node = access.node;
        }
        if (!project) return node;
        return end < 0 ? projectValue(node, access) : valueRawInObject(node, members[end], access);
    }

    /** Reads a filter operand's last named member, preserving Nothing. */
    static Object valueRawInObject(Object owner, String member, NodeWalker.Access access) {
        NodeWalker.tryAccessForValueRawInObject(owner, member, NodeConfig.DEFAULT, access);
        return access.present ? projected(access) : missing();
    }

    /**
     * Reads a precompiled path of String member names and Integer indexes.
     * The selector array is emitted once per filter, never parsed per candidate.
     * Missing and present-null remain distinct, including negative indexes.
     */
    public static Object indexedValue(Object current, Object[] selectors,
                                      int start, NodeWalker.Access access) {
        return _indexedValue(current, selectors, start, access, false);
    }

    /** Like indexedValue, with ValueRaw projection of the final element or member. */
    public static Object indexedValueRaw(Object current, Object[] selectors,
                                         int start, NodeWalker.Access access) {
        return _indexedValue(current, selectors, start, access, true);
    }

    private static Object _indexedValue(Object current, Object[] selectors,
                                        int start, NodeWalker.Access access, boolean project) {
        Object node = current;
        for (int i = start; i < selectors.length; i++) {
            if (node == null) return FilterExpr.PathExpr.NOTHING;
            Object selector = selectors[i];
            if (project && i == selectors.length - 1) {
                if (selector instanceof String) return valueRawInObject(node, (String) selector, access);
                NodeWalker.tryAccessForGetInArray(node, (Integer) selector, access);
                return access.present ? projectValue(access.node, access) : missing();
            }
            if (selector instanceof String) {
                NodeWalker.tryAccessForGetInObject(node, (String) selector, access);
            } else {
                NodeWalker.tryAccessForGetInArray(node, (Integer) selector, access);
            }
            if (!access.present) return FilterExpr.PathExpr.NOTHING;
            node = access.node;
        }
        return project ? projectValue(node, access) : node;
    }

    /**
     * Projects a standalone filter operand or indexed element. The ordinary
     * scalar fast path needs neither metadata nor writes to Access. Registered
     * external scalars remain native until comparison or function execution.
     */
    public static Object projectValue(Object node, NodeWalker.Access access) {
        if (node == null || node instanceof String || node instanceof Number
                || node instanceof Boolean || node == missing()) return node;
        if (NodeKind.plainOf(node.getClass()).isContainer()) return node;
        NodeMapper.toValueRaw(node, NodeConfig.DEFAULT, access);
        return projected(access);
    }

    private static Object projected(NodeWalker.Access access) {
        return access.kind.isValueCodec() ? codecRaw(access.node, access.kind) : access.node;
    }

    /**
     * Adapts a generated codec call's raw result. Non-scalar encodings and
     * null-returning codecs need an opaque filter operand: never classify their
     * raw Java representation as a structural node or logical null.
     */
    public static Object codecRaw(Object raw, NodeKind kind) {
        if (raw != null && kind.jsonType().isValue()) return raw;
        return new EncodedOperand(raw, kind);
    }

    /** Uses the exact cached property codec in a generated filter. */
    public static Object codecValue(Object node, ValueInfo codec) {
        if (node == null) return null;
        Object raw = codec.valueToRaw(node);
        switch (codec.rawJsonType) {
            case STRING: return codecRaw(raw, NodeKind.VALUE_CODEC_STRING);
            case NUMBER: return codecRaw(raw, NodeKind.VALUE_CODEC_NUMBER);
            case BOOLEAN: return codecRaw(raw, NodeKind.VALUE_CODEC_BOOLEAN);
            case OBJECT: return codecRaw(raw, NodeKind.VALUE_CODEC_MAP);
            case ARRAY: return codecRaw(raw, NodeKind.VALUE_CODEC_LIST);
            default: throw new IllegalArgumentException("unsupported codec encoding");
        }
    }

    // Only exceptional codec operands are boxed. Ordinary scalar and structural
    // operands remain unwrapped; this is not an OBNT node or a public result type.
    private static final class EncodedOperand {
        final Object raw;
        final NodeKind kind;

        EncodedOperand(Object raw, NodeKind kind) {
            this.raw = raw;
            this.kind = kind;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof EncodedOperand)) return false;
            EncodedOperand value = (EncodedOperand) other;
            return kind == value.kind && Nodes.equals(raw, value.raw);
        }

        @Override
        public int hashCode() {
            return 31 * kind.hashCode() + Nodes.hash(raw);
        }
    }

    static JsonType operandType(Object value) {
        return value instanceof EncodedOperand ? JsonType.UNKNOWN : JsonType.of(value);
    }

    static boolean operandEquals(Object left, Object right) {
        if (left instanceof EncodedOperand || right instanceof EncodedOperand) {
            if (!(left instanceof EncodedOperand) || !(right instanceof EncodedOperand)) return false;
            return left.equals(right);
        }
        return Nodes.equals(left, right);
    }

    static boolean isNullEncoding(Object value) {
        return value instanceof EncodedOperand && ((EncodedOperand) value).raw == null;
    }

    /** A path predicate tests presence, including values null, false and zero. */
    public static boolean exists(Object current, String[] members, NodeWalker.Access access) {
        return members.length == 0 || value(current, members, access) != FilterExpr.PathExpr.NOTHING;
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
        if (operandType(target) != JsonType.STRING ||
                operandType(argument) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        String pattern = Nodes.toString(argument);
        return text != null && pattern != null && compileRegex(engine, pattern).matches(text);
    }

    public static boolean search(Object target, Object argument, RegexEngine engine) {
        if (operandType(target) != JsonType.STRING ||
                operandType(argument) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        String pattern = Nodes.toString(argument);
        return text != null && pattern != null && compileRegex(engine, pattern).find(text);
    }

    public static boolean match(Object target, Regex compiled) {
        if (operandType(target) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        return text != null && compiled.matches(text);
    }

    public static boolean search(Object target, Regex compiled) {
        if (operandType(target) != JsonType.STRING) return false;
        String text = Nodes.toString(target);
        return text != null && compiled.find(text);
    }
}
