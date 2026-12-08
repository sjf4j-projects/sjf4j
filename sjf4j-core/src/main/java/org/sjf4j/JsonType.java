package org.sjf4j;

import org.sjf4j.exception.NodeException;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.meta.TypeInfo;

import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * JSON-semantic shape of an OBNT value.
 * <p>
 * Different Java representations can have the same shape; for example
 * {@link Map}, {@link JsonObject}, JOJO, and POJO all have {@link #OBJECT}
 * shape. Unlike {@link NodeKind}, this type is for object, array, and value
 * node shape decisions rather than runtime representation dispatch.
 */
public enum JsonType {
    OBJECT,
    ARRAY,
    STRING,
    NUMBER,
    INTEGER, // Defined in JSON-Schema; not generated automatically
    BOOLEAN,
    NULL,
    UNKNOWN;

    /**
     * Resolves the default logical JSON shape of an OBNT value, without
     * executing a codec or inspecting NodeConfig. Optional wrappers are transparent;
     * an empty wrapper has NULL shape.
     * Use {@link #rawOf(Class)} for the default raw encoding shape.
     */
    public static JsonType of(Object node) {
        NodeKind kind = NodeKind.of(node);
        JsonType shape = kind.jsonType();
        return shape != UNKNOWN ? shape : _resolveUnknownShape(node, kind);
    }

    /**
     * Tests logical JSON null without resolving a non-null value's complete
     * shape. The result is equivalent to {@code of(node).isNull()}.
     */
    public static boolean isNull(Object node) {
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node == null) return true;
        if (node instanceof Map || node instanceof List || node instanceof String
                || node instanceof Number || node instanceof Boolean || node instanceof JsonObject
                || node instanceof JsonArray || node instanceof Set || node instanceof Character
                || node instanceof Enum<?> || node.getClass().isArray()) return false;
        if (node instanceof OptionalInt) return !((OptionalInt) node).isPresent();
        if (node instanceof OptionalLong) return !((OptionalLong) node).isPresent();
        if (node instanceof OptionalDouble) return !((OptionalDouble) node).isPresent();
        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        return ti.valueSet == null && ti.oneOfInfo == null && ti.externalNode != null
                && ti.externalNode.nodeKind(node).jsonType() == NULL;
    }

    private static JsonType _resolveUnknownShape(Object node, NodeKind kind) {
        while (true) {
            switch (kind) {
                case OPTIONAL:
                    node = ((Optional<?>) node).orElse(null);
                    kind = NodeKind.of(node);
                    JsonType shape = kind.jsonType();
                    if (shape != UNKNOWN) return shape;
                    break;
                case OPTIONAL_INT:
                    return ((OptionalInt) node).isPresent() ? NUMBER : NULL;
                case OPTIONAL_LONG:
                    return ((OptionalLong) node).isPresent() ? NUMBER : NULL;
                case OPTIONAL_DOUBLE:
                    return ((OptionalDouble) node).isPresent() ? NUMBER : NULL;
                default:
                    return UNKNOWN;
            }
        }
    }

    /**
     * Resolves the JSON-semantic type implied by a Java class.
     * <p>
     * This method checks plain object, array, and value representations first,
     * then SJF4J-managed types. For {@code @NodeValue}, the configured value
     * binding's raw OBNT representation determines the shape. Optional classes
     * alone cannot determine whether their encoding is null or a contained value.
     */
    public static JsonType rawOf(Class<?> clazz) {
        NodeKind kind = NodeKind.plainOf(clazz);
        if (kind != NodeKind.UNKNOWN) return kind.jsonType();

        TypeInfo ti = TypeRegistry.registerTypeInfo(clazz);
        if (ti.valueSet != null) {
            return NodeKind.plainOf(ti.valueSet.defaultInfo.rawClazz).jsonType();
        } else if (ti.oneOfInfo != null) {
            return JsonType.UNKNOWN;
        } else if (ti.externalNode != null) {
            return ti.externalNode.jsonTypeOfClass(clazz);
        } else if (ti.pojoInfo != null) {
            return OBJECT;
        }

        return UNKNOWN;
    }

    /**
     * Resolves {@link JsonType} from a JSON Schema {@code type} keyword.
     * The {@code integer} schema type is distinct from {@code number}, even
     * though ordinary numeric Java values classify as {@link #NUMBER}.
     *
     * @throws NodeException if the keyword is not a recognized JSON Schema type
     */
    public static JsonType ofSchema(String type) {
        switch (type) {
            case "object": return JsonType.OBJECT;
            case "array": return JsonType.ARRAY;
            case "string": return JsonType.STRING;
            case "number": return JsonType.NUMBER;
            case "integer": return JsonType.INTEGER;
            case "boolean": return JsonType.BOOLEAN;
            case "null": return JsonType.NULL;
            default: throw new NodeException("unknown JSON Schema type '" + type + "'");
        }
    }

    /**
     * Returns true when this type is object.
     */
    public boolean isObject() {
        return this == OBJECT;
    }
    /**
     * Returns true when this type is array.
     */
    public boolean isArray() {
        return this == ARRAY;
    }
    /**
     * Returns true when this type is a scalar JSON shape, including null.
     */
    public boolean isValue() {
        return this == STRING || this == NUMBER || this == INTEGER || this == BOOLEAN || this == NULL;
    }
    /**
     * Returns true when this type is string.
     */
    public boolean isString() {
        return this == STRING;
    }
    /**
     * Returns true when this type is numeric.
     */
    public boolean isNumber() {
        return this == NUMBER || this == INTEGER;
    }
    /**
     * Returns true when this type is boolean.
     */
    public boolean isBoolean() {
        return this == BOOLEAN;
    }
    /**
     * Returns true when this type is null.
     */
    public boolean isNull() {
        return this == NULL;
    }
    /**
     * Returns true when this type is unknown.
     */
    public boolean isUnknown() {
        return this == UNKNOWN;
    }

}
