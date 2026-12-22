package org.sjf4j.processor.type;

import org.sjf4j.JsonType;

/**
 * Static representation and code generation classification for declared OBNT types.
 * Unlike the runtime representation, a declared type may have an unknown
 * concrete shape until execution.
 */
public enum CompiledNodeKind {
    VALUE_NULL(JsonType.NULL),

    /** Encoded JSON value; deliberately outside the OBNT node model. */
    WIRE_VALUE(JsonType.UNKNOWN),

    VALUE_STRING(JsonType.STRING),
    VALUE_STRING_CHARACTER(JsonType.STRING),
    VALUE_STRING_ENUM(JsonType.STRING),
    VALUE_NUMBER(JsonType.NUMBER),
    VALUE_BOOLEAN(JsonType.BOOLEAN),

    VALUE_CODEC_STRING(JsonType.STRING),
    VALUE_CODEC_NUMBER(JsonType.NUMBER),
    VALUE_CODEC_BOOLEAN(JsonType.BOOLEAN),
    // Raw container encodings are atomic logical values, not traversable nodes.
    VALUE_CODEC_MAP(JsonType.UNKNOWN),
    VALUE_CODEC_LIST(JsonType.UNKNOWN),

    OBJECT_MAP(JsonType.OBJECT),
    OBJECT_JSON_OBJECT(JsonType.OBJECT),
    OBJECT_JOJO(JsonType.OBJECT),
    OBJECT_POJO(JsonType.OBJECT),

    ARRAY_LIST(JsonType.ARRAY),
    ARRAY_JSON_ARRAY(JsonType.ARRAY),
    ARRAY_JAJO(JsonType.ARRAY),
    ARRAY_ARRAY(JsonType.ARRAY),
    ARRAY_SET(JsonType.ARRAY),

    /** Transparent native wrappers; the contained value determines the JSON shape. */
    OPTIONAL(JsonType.UNKNOWN),
    OPTIONAL_INT(JsonType.UNKNOWN),
    OPTIONAL_LONG(JsonType.UNKNOWN),
    OPTIONAL_DOUBLE(JsonType.UNKNOWN),

    /** The declared type cannot be classified. */
    UNKNOWN(JsonType.UNKNOWN),

    /** The concrete representation must be resolved at execution time. */
    COMPILE_TIME_UNKNOWN(JsonType.UNKNOWN);

    private final JsonType jsonType;

    CompiledNodeKind(JsonType jsonType) {
        this.jsonType = jsonType;
    }

    public JsonType jsonType() {
        return jsonType;
    }

    public boolean isNumber() {
        return jsonType == JsonType.NUMBER;
    }

    public boolean isString() {
        return jsonType == JsonType.STRING;
    }

    public boolean isBoolean() {
        return jsonType == JsonType.BOOLEAN;
    }

    /** Returns whether this kind represents a native Optional wrapper. */
    public boolean isOptional() {
        return this == OPTIONAL || this == OPTIONAL_INT
                || this == OPTIONAL_LONG || this == OPTIONAL_DOUBLE;
    }

    public boolean isValueCodec() {
        return this == VALUE_CODEC_STRING || this == VALUE_CODEC_NUMBER
                || this == VALUE_CODEC_BOOLEAN || this == VALUE_CODEC_MAP
                || this == VALUE_CODEC_LIST;
    }

    public boolean isValue() {
        return jsonType.isValue() || isValueCodec();
    }

    public boolean isObject() {
        return jsonType == JsonType.OBJECT;
    }

    public boolean isArray() {
        return jsonType == JsonType.ARRAY;
    }

    public boolean isRaw() {
        return this == VALUE_STRING || this == VALUE_NUMBER || this == VALUE_BOOLEAN || this == VALUE_NULL
                || this == OBJECT_MAP || this == ARRAY_LIST;
    }
}
