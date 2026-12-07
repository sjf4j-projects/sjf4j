package org.sjf4j.processor.code;

import org.sjf4j.processor.type.CompiledNodeKind;

/** Direct Java expressions for one statically resolved native Optional layer. */
public final class OptionalEmitter {
    private OptionalEmitter() {}

    /**
     * Tests presence of one wrapper layer, including a potentially null Java
     * reference. The operand must be a stable local or parameter.
     */
    public static String isPresent(CompiledNodeKind kind, String value, boolean nonNull) {
        requireOptional(kind);
        return nonNull ? value + ".isPresent()"
                : "(" + value + " != null && " + value + ".isPresent())";
    }

    /** Reads the content of a wrapper already proven present; primitives stay unboxed. */
    public static String get(CompiledNodeKind kind, String value) {
        switch (kind) {
            case OPTIONAL: return value + ".get()";
            case OPTIONAL_INT: return value + ".getAsInt()";
            case OPTIONAL_LONG: return value + ".getAsLong()";
            case OPTIONAL_DOUBLE: return value + ".getAsDouble()";
            default: throw invalidKind(kind);
        }
    }

    /**
     * Reads one layer as a nullable value, boxing primitive contents only when
     * required by the nullable result. The operand must be a stable local or parameter.
     */
    public static String unwrap(CompiledNodeKind kind, String value, boolean nonNull) {
        if (kind == CompiledNodeKind.OPTIONAL) {
            String content = value + ".orElse(null)";
            return nonNull ? content : "(" + value + " == null ? null : " + content + ")";
        }
        return "(" + isPresent(kind, value, nonNull) + " ? " + get(kind, value) + " : null)";
    }

    /** Constructs an empty wrapper of the given kind. */
    public static String empty(CompiledNodeKind kind) {
        return className(kind) + ".empty()";
    }

    /**
     * Wraps an already converted content value. For primitive wrappers, a
     * possibly null boxed operand must be a stable local or parameter.
     * A proven non-null operand uses the direct factory without a null guard.
     */
    public static String wrap(CompiledNodeKind kind, String value, boolean nonNull) {
        String owner = className(kind);
        if (kind == CompiledNodeKind.OPTIONAL) {
            return owner + (nonNull ? ".of(" : ".ofNullable(") + value + ")";
        }
        String present = owner + ".of(" + value + ")";
        return nonNull ? present : "(" + value + " == null ? " + empty(kind) + " : " + present + ")";
    }

    private static String className(CompiledNodeKind kind) {
        switch (kind) {
            case OPTIONAL: return "java.util.Optional";
            case OPTIONAL_INT: return "java.util.OptionalInt";
            case OPTIONAL_LONG: return "java.util.OptionalLong";
            case OPTIONAL_DOUBLE: return "java.util.OptionalDouble";
            default: throw invalidKind(kind);
        }
    }

    private static void requireOptional(CompiledNodeKind kind) {
        if (!kind.isOptional()) throw invalidKind(kind);
    }

    private static IllegalArgumentException invalidKind(CompiledNodeKind kind) {
        return new IllegalArgumentException("not an Optional kind: " + kind);
    }
}
