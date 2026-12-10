package org.sjf4j.schema;

import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.BinderFactory;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.path.PathSegment;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.Optionals;
import org.sjf4j.value.ValueInfo;

import java.io.Reader;
import java.util.Map;
import java.util.Optional;

/**
 * Shared schema JSON binding and runtime support for generated validators.
 * Keeps schema document parsing independent of application runtime settings.
 */
public final class SchemaSupport {
    private SchemaSupport() {}

    /** Only schema JSON binding needs to initialize a backend. */
    private static final class BinderHolder {
        private static final Binder<?, ?> BINDER =
                BinderFactory.jsonProvider().create(NodeConfig.EXACT_NUMBERS);
    }

    static JsonSchema readSchema(String json) {
        return (JsonSchema) BinderHolder.BINDER.readNode(json, JsonSchema.class);
    }

    static JsonSchema readSchema(Reader reader) {
        return (JsonSchema) BinderHolder.BINDER.readNode(reader, JsonSchema.class);
    }

    /** Reads schema JSON literals and documents with exact generic numbers. */
    public static Object readJsonValue(String json) {
        return BinderHolder.BINDER.readNode(json, Object.class);
    }

    /** Writes a schema document or literal for compiled schema snapshots. */
    public static String writeJsonValue(Object node) {
        return BinderHolder.BINDER.writeNodeAsString(node);
    }

    /**
     * Executes a compiled validator's diagnostic fallback at its original
     * instance location, without exposing path-aware SchemaPlan APIs.
     */
    public static void requireValid(SchemaPlan plan, Object node,
                                    PathSegment instancePs, boolean strictFormat) {
        ValidationContext ctx = new ValidationContext(true, strictFormat, false);
        if (!plan.evaluate(node, instancePs, ctx)) {
            throw new ValidationException(ctx.toResult(false));
        }
    }

    /**
     * Reads a member for generated schema validation using its scalar raw
     * ValueCodec representation. Property-level formats take precedence over
     * the runtime config's format selection.
     *
     * <p>Map/List-encoded value nodes remain atomic: their raw containers must
     * not be traversed as structural schema objects or arrays.
     */
    public static Object scalarValueInObject(Object owner, String key, NodeConfig config) {
        Asserts.notNull(config, "config");
        // The declared member metadata belongs to the actual object, not the wrapper.
        if (owner instanceof Optional<?>) owner = Optionals.unwrapAll(owner);
        return readScalar(owner, key, config, null, objectTypeInfo(owner), false);
    }

    /** Reads presence and the scalar codec representation together. */
    public static void accessScalarInObject(Object owner, String key, NodeConfig config, NodeWalker.Access out) {
        Asserts.notNull(config, "config");
        Asserts.notNull(out, "out");
        if (owner instanceof Optional<?>) owner = Optionals.unwrapAll(owner);
        readScalar(owner, key, config, out, objectTypeInfo(owner), false);
    }

    /** Metadata for an already shape-checked and unwrapped object. */
    public static TypeInfo objectTypeInfo(Object owner) {
        Asserts.notNull(owner, "owner");
        return owner instanceof Map || owner.getClass() == JsonObject.class
                ? TypeInfo.NONE : TypeRegistry.registerTypeInfo(owner.getClass());
    }

    /** Presence on a known object, using the metadata shared by this validation scope. */
    public static boolean containsInObject(Object owner, TypeInfo info, String key) {
        if (owner instanceof Map) return ((Map<?, ?>) owner).containsKey(key);
        if (owner instanceof JsonObject) return ((JsonObject) owner).containsKey(key);
        if (info.externalNode != null) return info.externalNode.containsInObject(owner, key);
        if (info.pojoInfo != null) {
            PropertyInfo property = info.pojoInfo.getPropertyNoAlias(key);
            return property != null && property.gettable;
        }
        return NodeWalker.containsInObject(owner, key);
    }

    /** Count on a known object, without reclassifying it. */
    public static int sizeInObject(Object owner, TypeInfo info) {
        if (owner instanceof Map) return ((Map<?, ?>) owner).size();
        if (owner instanceof JsonObject) return ((JsonObject) owner).size();
        if (info.externalNode != null) return info.externalNode.sizeInObject(owner);
        if (info.pojoInfo != null) return info.pojoInfo.gettableProperties.length;
        return NodeWalker.sizeInObject(owner);
    }

    /** Scalar read on an already shape-checked object. */
    public static Object scalarValueInObject(Object owner, TypeInfo info, String key, NodeConfig config) {
        return readScalar(owner, key, config, null, info, true);
    }

    /** Fused scalar read and presence on an already shape-checked object. */
    public static void accessScalarInObject(Object owner, TypeInfo info, String key,
                                            NodeConfig config, NodeWalker.Access out) {
        readScalar(owner, key, config, out, info, true);
    }

    private static Object readScalar(Object owner, String key, NodeConfig config,
                                     NodeWalker.Access out, TypeInfo ownerInfo, boolean shapeKnown) {
        Asserts.notNull(owner, "owner");
        Asserts.notNull(key, "key");
        Object value;
        ValueInfo codec = null;
        if (owner instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) owner;
            value = map.get(key);
            if (out != null) out.present = value != null || map.containsKey(key);
        } else if (!(owner instanceof JsonObject) && ownerInfo.externalNode != null
                && (shapeKnown || ownerInfo.externalNode.jsonType(owner) == JsonType.OBJECT)) {
            value = ownerInfo.externalNode.getInObject(owner, key);
            if (out != null) out.present = value != null || ownerInfo.externalNode.containsInObject(owner, key);
        } else if (!(owner instanceof JsonObject) && ownerInfo.pojoInfo != null) {
            PropertyInfo property = ownerInfo.pojoInfo.getPropertyNoAlias(key);
            boolean present = property != null && property.gettable;
            value = present ? property.invokeGetter(owner) : null;
            if (present) codec = property.valueInfo;
            if (out != null) out.present = present;
        } else {
            if (out != null) {
                NodeWalker.accessForGetInObject(owner, key, out);
                value = out.node;
            } else {
                value = NodeWalker.getInObject(owner, key);
            }
            if (value != null && ownerInfo.pojoInfo != null) {
                PropertyInfo property = ownerInfo.pojoInfo.getPropertyNoAlias(key);
                if (property != null && property.gettable) codec = property.valueInfo;
            }
        }
        Object scalar = scalarValue(value, codec, config);
        if (out != null) out.node = scalar;
        return scalar;
    }

    private static Object scalarValue(Object value, ValueInfo codec, NodeConfig config) {
        if (value == null) return null;

        if (codec == null) {
            while (NodeKind.plainOf(value.getClass()) == NodeKind.UNKNOWN) {
                Class<?> valueClass = value.getClass();
                TypeInfo valueInfo = TypeRegistry.registerTypeInfo(valueClass);
                if (valueInfo.valueSet != null) {
                    codec = valueInfo.requireValueInfo(config.valueFormat(valueClass));
                    break;
                }
                if (valueInfo.optionalKind == null) break;
                value = Optionals.unwrapAll(value);
                if (value == null) return null;
            }
        }

        if (codec == null) return value;
        switch (codec.rawJsonType) {
            case STRING:
            case NUMBER:
            case BOOLEAN:
                return codec.valueToRaw(value);
            default:
                return value;
        }
    }


}
