package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.value.ValueInfo;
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

    /**
     * Reads a precompiled path of String member names and Integer indexes.
     * Missing and present-null remain distinct, including negative indexes.
     */
    public static Object value(Object current, Object[] selectors, int start,
                               NodeWalker.Access access) {
        return _value(current, selectors, start, selectors.length, access);
    }

    /** Reads a filter operand, converting only the final selection to ValueRaw. */
    public static Object valueRaw(Object current, Object[] selectors, int start,
                                  NodeWalker.Access access) {
        int end = selectors.length;
        if (start == end) return valueRaw(current, access);
        Object owner = _value(current, selectors, start, end - 1, access);
        if (owner == null || owner == NodeWalker.MISSING) return NodeWalker.MISSING;
        Object selector = selectors[end - 1];
        if (selector instanceof String) return valueRawInObject(owner, (String) selector, access);
        NodeWalker.tryAccessForGetInArray(owner, (Integer) selector, access);
        return access.present ? valueRaw(access.node, access) : NodeWalker.MISSING;
    }

    private static Object _value(Object current, Object[] selectors, int start, int end,
                                 NodeWalker.Access access) {
        Object node = current;
        for (int i = start; i < end; i++) {
            if (node == null) return NodeWalker.MISSING;
            Object selector = selectors[i];
            if (selector instanceof String) {
                NodeWalker.tryAccessForGetInObject(node, (String) selector, access);
            } else {
                NodeWalker.tryAccessForGetInArray(node, (Integer) selector, access);
            }
            if (!access.present) return NodeWalker.MISSING;
            node = access.node;
        }
        return node;
    }

    /** Reads a filter operand's last named member, preserving Nothing. */
    static Object valueRawInObject(Object owner, String member, NodeWalker.Access access) {
        NodeWalker.tryAccessForValueRawInObject(owner, member, access, NodeConfig.DEFAULT);
        return access.present ? filterOperand(access) : NodeWalker.MISSING;
    }

    /** Converts a standalone filter operand or indexed element to ValueRaw. */
    public static Object valueRaw(Object node, NodeWalker.Access access) {
        if (node == null || node instanceof String || node instanceof Number
                || node instanceof Boolean || node == NodeWalker.MISSING) return node;
        if (NodeKind.plainOf(node.getClass()).isContainer()) return node;
        NodeMapper.toValueRaw(node, access, NodeConfig.DEFAULT);
        return filterOperand(access);
    }

    private static Object filterOperand(NodeWalker.Access access) {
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
            return NodeWalker.equals(raw, kind, value.raw, value.kind, NodeConfig.DEFAULT);
        }

        @Override
        public int hashCode() {
            return NodeWalker.hash(raw, kind, NodeConfig.DEFAULT);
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
        return NodeWalker.equals(left, right, NodeConfig.DEFAULT);
    }

    static boolean isNullEncoding(Object value) {
        return value instanceof EncodedOperand && ((EncodedOperand) value).raw == null;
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
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).matches(text);
    }

    public static boolean search(Object target, Object argument, RegexEngine engine) {
        if (operandType(target) != JsonType.STRING ||
                operandType(argument) != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).find(text);
    }

    public static boolean match(Object target, Regex compiled) {
        if (operandType(target) != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.matches(text);
    }

    public static boolean search(Object target, Regex compiled) {
        if (operandType(target) != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.find(text);
    }
}
