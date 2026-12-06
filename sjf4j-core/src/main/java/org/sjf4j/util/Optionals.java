package org.sjf4j.util;

import org.sjf4j.NodeKind;

import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

/**
 * Native Optional wrapper operations and content type resolution.
 * Wrapping and unwrapping operate on one layer only; mapping, copying,
 * traversal and recursive null semantics belong to the caller.
 */
public final class Optionals {
    private Optionals() {}


    /**
     * Classifies the four native Optional classes without a registry lookup.
     *
     * @param clazz the class to classify, or {@code null}
     * @return the native Optional kind, or {@link NodeKind#UNKNOWN}
     */
    public static NodeKind kindOf(Class<?> clazz) {
        if (clazz == Optional.class) return NodeKind.OPTIONAL;
        if (clazz == OptionalInt.class) return NodeKind.OPTIONAL_INT;
        if (clazz == OptionalLong.class) return NodeKind.OPTIONAL_LONG;
        if (clazz == OptionalDouble.class) return NodeKind.OPTIONAL_DOUBLE;
        return NodeKind.UNKNOWN;
    }

    /**
     * Unwraps one non-null wrapper of the supplied kind.
     * Empty wrappers produce Java null; primitive contents are boxed.
     * Nested Optional values are returned unchanged.
     *
     * @param node the non-null wrapper
     * @param kind the physical kind of the wrapper
     * @return the contained value, or {@code null} if empty
     * @throws IllegalArgumentException if the kind is not an Optional kind
     * @throws ClassCastException if the wrapper does not match the kind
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
     * Wraps one already-converted content value; null produces an empty wrapper.
     * Primitive wrappers require the corresponding boxed type
     * ({@link Integer}, {@link Long}, or {@link Double}); no coercion is performed.
     *
     * @param content the converted content, or {@code null}
     * @param kind the target Optional kind
     * @return a wrapper containing the value, or an empty wrapper
     * @throws IllegalArgumentException if the kind is not an Optional kind
     * @throws ClassCastException if the content is incompatible with a primitive wrapper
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
     * Raw Optional uses Object; parameterized Optional retains its type argument,
     * including nested generic structure. For a wildcard or type variable
     * describing the wrapper itself, resolution follows the first upper bound.
     * Primitive wrappers use their corresponding boxed numeric type.
     *
     * @param type the declared wrapper type
     * @param kind the physical kind of the wrapper
     * @return the declared content type, or {@link Object} for a raw Optional
     * @throws IllegalArgumentException if the kind is not an Optional kind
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
                return type instanceof Class<?> ?
                        Object.class : Types.resolveTypeArgument(type, Optional.class, 0);
            case OPTIONAL_INT: return Integer.class;
            case OPTIONAL_LONG: return Long.class;
            case OPTIONAL_DOUBLE: return Double.class;
            default: throw new IllegalArgumentException("not an Optional kind: " + kind);
        }
    }


}
