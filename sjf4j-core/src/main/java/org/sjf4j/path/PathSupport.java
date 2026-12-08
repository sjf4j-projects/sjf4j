package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.node.NodeWalker;

import java.lang.reflect.Type;

/**
 * Shared path operations for generated navigators.
 *
 * <p>Generated navigators provide precomputed path segments, avoiding
 * runtime JSONPath parsing and FilterExpr interpretation. Filter access retains
 * present-null versus absent; Ensure reads defer creation and write metadata.</p>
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

    /** Append selector for a generated Ensure continuation. */
    public static final Object APPEND = new Object();

    /**
     * Completes a partially read dynamic Ensure path. Only the cold path
     * allocates the owner and selector arrays. Prefix owners have already
     * been read; resolving their declared types never calls their getters.
     * Selectors are member names, integer indexes, or {@link #APPEND}.
     */
    public static Object ensurePath(Object[] owners, Object[] selectors, int missing, boolean nextObject) {
        NodeWalker.Access access = new NodeWalker.Access();
        Type type = Object.class;
        Object owner = owners[0];
        for (int i = 0; i < selectors.length; i++) {
            if (i <= missing) owner = owners[i];
            if (type == null || type == Object.class) type = owner.getClass();
            Object selector = selectors[i];
            boolean indexed = selector == APPEND || selector instanceof Integer;
            if (i <= missing) {
                if (indexed) {
                    NodeWalker.resolvePutAccessInArray(owner, type, selector == APPEND ? null : (Integer) selector, access);
                } else {
                    NodeWalker.resolvePutAccessInObject(owner, type, (String) selector, access);
                }
                if (i < missing) {
                    type = access.type;
                    continue;
                }
            } else if (indexed) {
                NodeWalker.putAccessInArray(owner, type, selector == APPEND ? null : (Integer) selector, access);
            } else {
                NodeWalker.putAccessInObject(owner, type, (String) selector, access);
            }
            Object following = i + 1 < selectors.length ? selectors[i + 1] : null;
            boolean object = i + 1 < selectors.length
                    ? following != APPEND && !(following instanceof Integer) : nextObject;
            owner = ensureChild(owner, selector, object, access);
            type = access.type;
        }
        return owner;
    }

    /** Returns an existing child or creates and stores a missing one using write metadata. */
    static Object ensureChild(Object owner, Object selector, boolean object, NodeWalker.Access access) {
        if (!JsonType.of(access.node).isNull()) return access.node;
        if (!access.puttable) throw new NodeException("cannot create ensure child at " + selector);
        Object child = object ? NodeWalker.createObjectNode(access.type) : NodeWalker.createArrayNode(access.type);
        if (selector == APPEND) NodeWalker.addInArray(owner, child);
        else if (selector instanceof Integer) NodeWalker.putInArray(owner, (Integer) selector, child);
        else NodeWalker.putInObject(owner, (String) selector, child);
        return child;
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
