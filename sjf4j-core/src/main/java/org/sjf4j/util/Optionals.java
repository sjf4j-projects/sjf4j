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
 * Physical operations on native Optional wrappers. Conversion, traversal and
 * recursive logical semantics belong to the calling node operation.
 */
public final class Optionals {
    private Optionals() {}


    /** Returns the native Optional kind, or UNKNOWN for any other class. */
    public static NodeKind kindOf(Class<?> clazz) {
        if (clazz == Optional.class) return NodeKind.OPTIONAL;
        if (clazz == OptionalInt.class) return NodeKind.OPTIONAL_INT;
        if (clazz == OptionalLong.class) return NodeKind.OPTIONAL_LONG;
        if (clazz == OptionalDouble.class) return NodeKind.OPTIONAL_DOUBLE;
        return NodeKind.UNKNOWN;
    }

    /** Unwraps exactly one layer; empty wrappers produce Java null. */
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

    /** Wraps one already-converted content value; null produces an empty wrapper. */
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
