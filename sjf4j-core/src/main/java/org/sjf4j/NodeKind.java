package org.sjf4j;

import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.NodeException;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.Asserts;
import org.sjf4j.value.ValueCodec;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Runtime representation and dispatch classification for OBNT values.
 * <p>
 * Each value identifies the Java representation used at runtime, such as a
 * {@link Map} object node, a {@link List} array node, or a POJO. Use
 * {@link JsonType} for JSON-semantic shape decisions rather than this
 * representation classification.
 */
public enum NodeKind {
    /** Represents a null value node. */
    VALUE_NULL(JsonType.NULL),

    /** Represents a string value node. */
    VALUE_STRING(JsonType.STRING),
    /** Represents a character as a string value. */
    VALUE_STRING_CHARACTER(JsonType.STRING),
    /** Represents an enum as a string value. */
    VALUE_STRING_ENUM(JsonType.STRING),
    /** Represents an external string value. */
    VALUE_STRING_EXTERNAL(JsonType.STRING),

    /** Represents a numeric value node. */
    VALUE_NUMBER(JsonType.NUMBER),
    /** Represents an external numeric value. */
    VALUE_NUMBER_EXTERNAL(JsonType.NUMBER),

    /** Represents a boolean value node. */
    VALUE_BOOLEAN(JsonType.BOOLEAN),
    /** Represents an external boolean value. */
    VALUE_BOOLEAN_EXTERNAL(JsonType.BOOLEAN),

    /**
     * Logical value bindings classified by their default raw encoding.
     * MAP and LIST remain atomic value nodes, not traversable object/array nodes.
     * A different NodeConfig format may select another encoding.
     */
    VALUE_CODEC_STRING(JsonType.STRING),
    VALUE_CODEC_NUMBER(JsonType.NUMBER),
    VALUE_CODEC_BOOLEAN(JsonType.BOOLEAN),
    VALUE_CODEC_MAP(JsonType.UNKNOWN),
    VALUE_CODEC_LIST(JsonType.UNKNOWN),

    /** Represents a {@link Map} object. */
    OBJECT_MAP(JsonType.OBJECT),
    /** Represents a standard {@link JsonObject}. */
    OBJECT_JSON_OBJECT(JsonType.OBJECT),
    /** Represents a custom JsonObject subtype (JOJO). */
    OBJECT_JOJO(JsonType.OBJECT),
    /** Represents a Plain Old Java Object (POJO). */
    OBJECT_POJO(JsonType.OBJECT),
    /** Represents an external object node. */
    OBJECT_EXTERNAL(JsonType.OBJECT),

    /** Represents a {@link List} collection. */
    ARRAY_LIST(JsonType.ARRAY),
    /** Represents a {@link JsonArray}. */
    ARRAY_JSON_ARRAY(JsonType.ARRAY),
    /** Represents a custom JsonArray subtype (JAJO). */
    ARRAY_JAJO(JsonType.ARRAY),
    /** Represents a Java array. */
    ARRAY_ARRAY(JsonType.ARRAY),
    /** Represents a {@link Set}. */
    ARRAY_SET(JsonType.ARRAY),
    /** Represents an external array node. */
    ARRAY_EXTERNAL(JsonType.ARRAY),

    /** Transparent JDK Optional wrapper; the contained value determines its JSON shape. */
    OPTIONAL(JsonType.UNKNOWN),
    OPTIONAL_INT(JsonType.UNKNOWN),
    OPTIONAL_LONG(JsonType.UNKNOWN),
    OPTIONAL_DOUBLE(JsonType.UNKNOWN),

    /** Represents an unclassified runtime representation. */
    UNKNOWN(JsonType.UNKNOWN),

    /** An absent selection, not an OBNT value or a JSON shape. */
    MISSING(JsonType.UNKNOWN),

    /** Encoded JSON value; deliberately outside the OBNT node model. */
    WIRE_VALUE(JsonType.UNKNOWN);

    private final JsonType jsonType;

    NodeKind(JsonType jsonType) {
        this.jsonType = jsonType;
    }

    /**
     * Returns the logical JSON shape of this representation.
     * Codec-backed Map/List values are atomic leaves with unknown shape.
     * Optional wrappers have no fixed shape; use {@link JsonType#of(Object)} for a value.
     */
    public JsonType jsonType() {
        return jsonType;
    }


    /**
     * Classifies a runtime value, including registered codecs and external nodes.
     * The class of a non-null value may be analyzed and cached on first use.
     */
    public static NodeKind of(Object node) {
        if (node == null) return VALUE_NULL;
        Class<?> clazz = node.getClass();
        NodeKind kind = plainOf(clazz);
        if (kind != NodeKind.UNKNOWN) return kind;
        if (clazz == Object.class && node == NodeWalker.MISSING) return MISSING;

        TypeInfo ti = TypeRegistry.registerTypeInfo(clazz);
        if (ti.valueSet != null) {
            return ti.valueSet.defaultInfo.nodeKind;
        } else if (ti.oneOfInfo != null) {
            return NodeKind.UNKNOWN;
        } else if (ti.externalNode != null) {
            return ti.externalNode.nodeKind(node);
        } else if (ti.pojoInfo != null) {
            return NodeKind.OBJECT_POJO;
        } else if (ti.optionalKind != null) {
            return ti.optionalKind;
        }

        return NodeKind.UNKNOWN;
    }

    /**
     * Classifies plain Java representations without consulting managed metadata.
     * Native Optional wrappers are classified through {@link TypeRegistry}.
     * An unrecognized class returns {@link #UNKNOWN}.
     */
    public static NodeKind plainOf(Class<?> clazz) {
        Asserts.notNull(clazz, "clazz");
        if (clazz == Object.class) {
            return UNKNOWN;
        } else if (clazz == String.class) {
            return VALUE_STRING;
        } else if (clazz == Boolean.class) {
            return VALUE_BOOLEAN;
        } else if (clazz.isPrimitive()) {
            if (clazz == char.class) {
                return VALUE_STRING_CHARACTER;
            } else if (clazz == boolean.class) {
                return VALUE_BOOLEAN;
            } else if (clazz == void.class) {
                return VALUE_NULL;
            } else {
                return VALUE_NUMBER;
            }
        } else if (Number.class.isAssignableFrom(clazz)) {
            return VALUE_NUMBER;
        } else if (Map.class.isAssignableFrom(clazz)) {
            return OBJECT_MAP;
        } else if (List.class.isAssignableFrom(clazz)) {
            return ARRAY_LIST;
        } else if (clazz == JsonObject.class) {
            return OBJECT_JSON_OBJECT;
        } else if (JsonObject.class.isAssignableFrom(clazz)) {
            return OBJECT_JOJO;
        } else if (clazz == JsonArray.class) {
            return ARRAY_JSON_ARRAY;
        } else if (JsonArray.class.isAssignableFrom(clazz)) {
            return ARRAY_JAJO;
        } else if (clazz.isArray()) {
            return ARRAY_ARRAY;
        } else if (Set.class.isAssignableFrom(clazz)) {
            return ARRAY_SET;
        } else if (clazz == Character.class) {
            return VALUE_STRING_CHARACTER;
        } else if (Enum.class.isAssignableFrom(clazz)) {
            return VALUE_STRING_ENUM;
        } else if (clazz == Void.class) {
            return VALUE_NULL;
        } else if (clazz == WireValue.class) {
            return WIRE_VALUE;
        }
        return UNKNOWN;
    }

    public boolean isNumber() {
        return this == VALUE_NUMBER || this == VALUE_NUMBER_EXTERNAL
                || this == VALUE_CODEC_NUMBER;
    }

    public boolean isString() {
        return this == VALUE_STRING || this == VALUE_STRING_CHARACTER
                || this == VALUE_STRING_ENUM || this == VALUE_STRING_EXTERNAL
                || this == VALUE_CODEC_STRING;
    }

    public boolean isBoolean() {
        return this == VALUE_BOOLEAN || this == VALUE_BOOLEAN_EXTERNAL
                || this == VALUE_CODEC_BOOLEAN;
    }

    public boolean isNull() {
        return this == VALUE_NULL;
    }

    /** Returns whether this is an encoded JSON value rather than an OBNT node. */
    public boolean isWireValue() {
        return this == WIRE_VALUE;
    }

    /**
     * Rejects encoded wire payloads at APIs that operate on OBNT nodes.
     * WireValue is intentionally supported only by the Binding read/write path.
     *
     * @param node the value to check
     * @throws NodeException if the value is a WireValue
     */
    public static void requireObnt(Object node) {
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node instanceof WireValue) {
            throw new NodeException("WireValue is not an OBNT node; use Binding to read or write it");
        }
    }

    /** Returns whether this is a transparent JDK Optional representation. */
    public boolean isOptional() {
        return this == OPTIONAL || this == OPTIONAL_INT || this == OPTIONAL_LONG || this == OPTIONAL_DOUBLE;
    }

    /**
     * Returns whether this kind identifies an external node representation.
     * External null and unknown nodes use the shared VALUE_NULL and UNKNOWN kinds.
     */
    public boolean isExternal() {
        return this == OBJECT_EXTERNAL || this == ARRAY_EXTERNAL
                || this == VALUE_NUMBER_EXTERNAL || this == VALUE_STRING_EXTERNAL
                || this == VALUE_BOOLEAN_EXTERNAL;
    }

    public boolean isValueCodec() {
        return this == VALUE_CODEC_STRING || this == VALUE_CODEC_NUMBER
                || this == VALUE_CODEC_BOOLEAN || this == VALUE_CODEC_MAP
                || this == VALUE_CODEC_LIST;
    }

    public boolean isValue() {
        return isNumber() || isString() || isBoolean() || isNull()
                || this == VALUE_CODEC_MAP || this == VALUE_CODEC_LIST;
    }

    public boolean isObject() {
        return this == OBJECT_MAP || this == OBJECT_JSON_OBJECT
                || this == OBJECT_JOJO || this == OBJECT_POJO
                || this == OBJECT_EXTERNAL;
    }

    public boolean isArray() {
        return this == ARRAY_LIST || this == ARRAY_JSON_ARRAY
                || this == ARRAY_JAJO || this == ARRAY_ARRAY
                || this == ARRAY_SET || this == ARRAY_EXTERNAL;
    }

    public boolean isContainer() {
        return isObject() || isArray();
    }

    /**
     * Returns true for unknown/unclassified kind.
     */
    public boolean isUnknown() {
        return this == UNKNOWN;
    }

    /** Returns true for an absent selection, not a present unknown value. */
    public boolean isMissing() {
        return this == MISSING;
    }

    /**
     * Returns true for raw codec representations: scalar values, {@link Map}, or
     * {@link List}.
     */
    public boolean isRaw() {
        return this == VALUE_STRING || this == VALUE_NUMBER || this == VALUE_BOOLEAN || this == VALUE_NULL ||
                this == OBJECT_MAP || this == ARRAY_LIST;
    }

}
