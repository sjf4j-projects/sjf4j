package org.sjf4j.util;

import org.sjf4j.NodeKind;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

/**
 * Physical operations on native Optional wrappers. Conversion, traversal and
 * recursive logical semantics belong to the calling node operation.
 */
public final class OptionalSupport {
    private OptionalSupport() {}

    /** Unwraps exactly one layer; empty wrappers produce Java null. */
    public static Object unwrap(Object node, NodeKind kind) {
        switch (kind) {
            case OPTIONAL:
                return ((Optional<?>) node).orElse(null);
            case OPTIONAL_INT:
                OptionalInt intValue = (OptionalInt) node;
                return intValue.isPresent() ? Integer.valueOf(intValue.getAsInt()) : null;
            case OPTIONAL_LONG:
                OptionalLong longValue = (OptionalLong) node;
                return longValue.isPresent() ? Long.valueOf(longValue.getAsLong()) : null;
            case OPTIONAL_DOUBLE:
                OptionalDouble doubleValue = (OptionalDouble) node;
                return doubleValue.isPresent() ? Double.valueOf(doubleValue.getAsDouble()) : null;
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
}
