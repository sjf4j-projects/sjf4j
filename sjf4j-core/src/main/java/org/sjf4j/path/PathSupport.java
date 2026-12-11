package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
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

    /** Reads a filter value, converting only the final selection to ValueRaw. */
    public static Object valueRaw(Object current, Object[] selectors, int start,
                                  NodeWalker.Access access) {
        int end = selectors.length;
        if (start == end) {
            return current == NodeWalker.MISSING ? access.missingValueRaw()
                    : NodeMapper.toValueRaw(current, null, access, NodeConfig.DEFAULT);
        }
        Object owner = value(current, selectors, start, end - 1, access);
        if (owner == null || owner == NodeWalker.MISSING) {
            return access.missingValueRaw();
        }
        Object selector = selectors[end - 1];
        if (selector instanceof String) {
            NodeWalker.tryAccessForValueRawInObject(owner, (String) selector, access, NodeConfig.DEFAULT);
            return access.present ? access.node : NodeWalker.MISSING;
        }
        NodeWalker.tryAccessForGetInArray(owner, (Integer) selector, access);
        return access.present ? NodeMapper.toValueRaw(access.node, null, access, NodeConfig.DEFAULT)
                : access.missingValueRaw();
    }

    /**
     * Reads the range [start, end) of a precompiled path of String member names
     * and Integer indexes. Missing and present-null remain distinct.
     */
    public static Object value(Object current, Object[] selectors, int start, int end,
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
    public static boolean match(Object target, JsonType targetType, Object argument, JsonType argumentType, RegexEngine engine) {
        if (targetType != JsonType.STRING || argumentType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).matches(text);
    }

    public static boolean search(Object target, JsonType targetType, Object argument, JsonType argumentType, RegexEngine engine) {
        if (targetType != JsonType.STRING || argumentType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).find(text);
    }

    public static boolean match(Object target, JsonType targetType, Regex compiled) {
        if (targetType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.matches(text);
    }

    public static boolean search(Object target, JsonType targetType, Regex compiled) {
        if (targetType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.find(text);
    }
}
