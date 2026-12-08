package org.sjf4j.path;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.Optionals;
import org.sjf4j.util.Types;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.node.NodeWalker;

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

    /**
     * Reads an existing Ensure intermediate without resolving write metadata.
     * Null indicates that the full Ensure operation is required, either for
     * materialization or for a representation with per-member write types.
     * Stored child wrappers are retained.
     */
    public static Object readEnsureInObject(Object owner, String key) {
        Asserts.notNull(key, "key");
        while (owner instanceof Optional<?>) owner = ((Optional<?>) owner).orElse(null);
        if (owner == null) return null;
        Object child;
        if (owner instanceof Map) {
            child = ((Map<?, ?>) owner).get(key);
        } else if (owner.getClass() == JsonObject.class) {
            child = ((JsonObject) owner).getNode(key);
        } else {
            ExternalNode<Object, Object> adapter = TypeRegistry.registerTypeInfo(owner.getClass()).externalNode;
            if (adapter == null || !adapter.hasUniformChildType()
                    || adapter.jsonType(owner) != JsonType.OBJECT) return null;
            child = adapter.getInObject(owner, key);
            return existingExternalChild(adapter, child);
        }
        return JsonType.isNull(child) ? null : child;
    }

    /** Indexed counterpart to {@link #readEnsureInObject}; append always uses the cold path. */
    public static Object readEnsureInArray(Object owner, int index) {
        while (owner instanceof Optional<?>) owner = ((Optional<?>) owner).orElse(null);
        if (owner == null) return null;
        Object child;
        if (owner instanceof List) {
            List<?> list = (List<?>) owner;
            int size = list.size();
            int pos = index < 0 ? size + index : index;
            child = pos >= 0 && pos < size ? list.get(pos) : null;
        } else if (owner instanceof JsonArray) {
            child = ((JsonArray) owner).getNode(index);
        } else if (owner.getClass().isArray()) {
            int size = Array.getLength(owner);
            int pos = index < 0 ? size + index : index;
            child = pos >= 0 && pos < size ? Array.get(owner, pos) : null;
        } else {
            ExternalNode<Object, Object> adapter = TypeRegistry.registerTypeInfo(owner.getClass()).externalNode;
            if (adapter == null || !adapter.hasUniformChildType()
                    || adapter.jsonType(owner) != JsonType.ARRAY) return null;
            child = adapter.getInArray(owner, index);
            return existingExternalChild(adapter, child);
        }
        return JsonType.isNull(child) ? null : child;
    }

    private static Object existingExternalChild(ExternalNode<Object, Object> adapter, Object child) {
        if (child == null) return null;
        // Uniform native ASTs can classify a child with the already-resolved adapter.
        if (adapter.nodeType().isInstance(child)) {
            return adapter.nodeKind(child).jsonType() == JsonType.NULL ? null : child;
        }
        return JsonType.isNull(child) ? null : child;
    }

    /**
     * Resolves the child type of an already-read fast-path owner without
     * re-reading its members. Called only when a later Ensure step needs type
     * metadata; declared Optional and generic container types are preserved.
     */
    public static Type ensureChildType(Object owner, Type type, boolean indexed) {
        while (owner instanceof Optional<?>) {
            type = Optionals.contentType(type, NodeKind.OPTIONAL);
            owner = ((Optional<?>) owner).orElse(null);
        }
        if (type == null || type == Object.class) type = owner.getClass();
        if (owner instanceof Map) return Types.resolveTypeArgument(type, Map.class, 1);
        if (owner instanceof List) return Types.resolveTypeArgument(type, List.class, 0);
        if (owner.getClass() == JsonObject.class || owner instanceof JsonArray) return Object.class;
        if (indexed && owner.getClass().isArray()) {
            return type instanceof GenericArrayType ? ((GenericArrayType) type).getGenericComponentType()
                    : owner.getClass().getComponentType();
        }
        ExternalNode<Object, Object> adapter = TypeRegistry.registerTypeInfo(owner.getClass()).externalNode;
        if (adapter != null && adapter.hasUniformChildType()) return adapter.childType();
        throw new NodeException("cannot resolve deferred ensure child type");
    }

    /**
     * Performs the full object Ensure step and returns its child and declared
     * type in a reusable holder. Only the slow path requires the holder.
     */
    public static NodeWalker.Access ensureInObject(Object owner, Type type, String key,
                                                   boolean nextObject, NodeWalker.Access access) {
        if (JsonType.isNull(owner)) throw new NodeException("missing ensure parent");
        if (access == null) access = new NodeWalker.Access();
        NodeWalker.putAccessInObject(owner, type, key, access);
        if (JsonType.isNull(access.node)) {
            if (!access.puttable) throw new NodeException("cannot create ensure member '" + key + "'");
            Object child = createEnsureChild(access.type, nextObject);
            NodeWalker.putInObject(owner, key, child);
            access.node = child;
        }
        return access;
    }

    /** Performs the full indexed Ensure step; a null index means append. */
    public static NodeWalker.Access ensureInArray(Object owner, Type type, Integer index,
                                                  boolean nextObject, NodeWalker.Access access) {
        if (JsonType.isNull(owner)) throw new NodeException("missing ensure parent");
        if (access == null) access = new NodeWalker.Access();
        NodeWalker.putAccessInArray(owner, type, index, access);
        if (JsonType.isNull(access.node)) {
            if (!access.puttable) throw new NodeException("cannot create ensure array element at " + index);
            Object child = createEnsureChild(access.type, nextObject);
            if (index == null) NodeWalker.addInArray(owner, child);
            else NodeWalker.putInArray(owner, index, child);
            access.node = child;
        }
        return access;
    }

    private static Object createEnsureChild(Type type, boolean object) {
        return object ? NodeWalker.createObjectNode(type) : NodeWalker.createArrayNode(type);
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
