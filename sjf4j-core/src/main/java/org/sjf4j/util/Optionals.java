package org.sjf4j.util;

import org.sjf4j.NodeKind;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

/**
 * Native Optional wrapper operations and content type resolution.
 * Wrap/unwrap operations handle one layer. unwrapAll is reserved for cases that
 * need to inspect the underlying runtime representation. Navigation results retain
 * their stored wrappers; JSON semantics are interpreted by the relevant operation.
 */
public final class Optionals {
    private Optionals() {}


    /**
     * Classifies the four native Optional classes without a registry lookup.
     * Returns {@code null} for any other class, including null.
     */
    public static NodeKind kindOf(Class<?> clazz) {
        if (clazz == Optional.class) return NodeKind.OPTIONAL;
        if (clazz == OptionalInt.class) return NodeKind.OPTIONAL_INT;
        if (clazz == OptionalLong.class) return NodeKind.OPTIONAL_LONG;
        if (clazz == OptionalDouble.class) return NodeKind.OPTIONAL_DOUBLE;
        return null;
    }

    /**
     * Unwraps one non-null wrapper of the supplied kind.
     * Empty wrappers produce Java null; primitive contents are boxed.
     * Nested Optional values are returned unchanged.
     */
    public static Object unwrap(Object node, NodeKind kind) {
        switch (kind) {
            case OPTIONAL:
                return ((Optional<?>) node).orElse(null);
            case OPTIONAL_INT:
                OptionalInt intValue = (OptionalInt) node;
                return intValue.isPresent() ? intValue.getAsInt() : null;
            case OPTIONAL_LONG:
                OptionalLong longValue = (OptionalLong) node;
                return longValue.isPresent() ? longValue.getAsLong() : null;
            case OPTIONAL_DOUBLE:
                OptionalDouble doubleValue = (OptionalDouble) node;
                return doubleValue.isPresent() ? doubleValue.getAsDouble() : null;
            default:
                throw new IllegalArgumentException("not an Optional kind: " + kind);
        }
    }

    /**
     * Removes all native Optional layers to expose the underlying runtime value.
     * Returns {@code null} if any layer is empty; non-Optional values are unchanged.
     * Use only when the underlying representation itself must be inspected.
     */
    public static Object unwrapAll(Object node) {
        while (node != null) {
            NodeKind kind = kindOf(node.getClass());
            if (kind == null) return node;
            node = unwrap(node, kind);
        }
        return null;
    }

    /** Returns true for Java null or a native Optional containing no logical value. */
    public static boolean isNullOrEmpty(Object node) {
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node == null) return true;
        if (node instanceof OptionalInt) return !((OptionalInt) node).isPresent();
        if (node instanceof OptionalLong) return !((OptionalLong) node).isPresent();
        if (node instanceof OptionalDouble) return !((OptionalDouble) node).isPresent();
        return false;
    }

    /**
     * Wraps one already-converted content value; null produces an empty wrapper.
     * Primitive wrappers require the corresponding boxed type
     * ({@link Integer}, {@link Long}, or {@link Double}); no coercion is performed.
     */
    public static Object wrap(Object content, NodeKind kind) {
        switch (kind) {
            case OPTIONAL:
                return Optional.ofNullable(content);
            case OPTIONAL_INT:
                return content == null ? OptionalInt.empty() : OptionalInt.of((Integer) content);
            case OPTIONAL_LONG:
                return content == null ? OptionalLong.empty() : OptionalLong.of((Long) content);
            case OPTIONAL_DOUBLE:
                return content == null ? OptionalDouble.empty() : OptionalDouble.of((Double) content);
            default:
                throw new IllegalArgumentException("not an Optional kind: " + kind);
        }
    }

    /**
     * Resolves the declared content type of the supplied Optional kind.
     * Raw, unknown or non-Optional declarations use Object; parameterized Optional retains its type argument,
     * including nested generic structure. For a wildcard or type variable
     * describing the wrapper itself, resolution follows the first upper bound.
     * Primitive wrappers use their corresponding boxed numeric type.
     */
    public static Type contentType(Type type, NodeKind kind) {
        switch (kind) {
            case OPTIONAL:
                if (type instanceof WildcardType) {
                    Type[] bounds = ((WildcardType) type).getUpperBounds();
                    return bounds.length == 0 ? Object.class : contentType(bounds[0], kind);
                }
                if (type instanceof TypeVariable<?>) {
                    Type[] bounds = ((TypeVariable<?>) type).getBounds();
                    return bounds.length == 0 ? Object.class : contentType(bounds[0], kind);
                }
                if (type instanceof ParameterizedType) {
                    ParameterizedType pt = (ParameterizedType) type;
                    if (pt.getRawType() == Optional.class) return pt.getActualTypeArguments()[0];
                }
                return Object.class;
            case OPTIONAL_INT: return Integer.class;
            case OPTIONAL_LONG: return Long.class;
            case OPTIONAL_DOUBLE: return Double.class;
            default: throw new IllegalArgumentException("not an Optional kind: " + kind);
        }
    }


}
