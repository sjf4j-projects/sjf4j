package org.sjf4j.node;

import java.math.BigInteger;
import java.math.BigDecimal;
import org.sjf4j.meta.ContainerInfo;
import org.sjf4j.InternalAccess;
import org.sjf4j.binding.WireValue;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.meta.CreatorInfo;
import org.sjf4j.meta.CreatorState;
import org.sjf4j.meta.LazyTypeInfo;
import org.sjf4j.meta.OneOfInfo;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Optionals;
import org.sjf4j.util.Strings;
import org.sjf4j.util.Types;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.value.ValueSet;

import java.lang.reflect.Array;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.RandomAccess;
import java.util.Set;


/**
 * Runtime mapper for converting between OBNT node representations.
 *
 * <p>Supports structural conversion between POJOs, JOJOs, maps, lists,
 * arrays, sets, {@link JsonObject}, and {@link JsonArray}, including
 * {@link org.sjf4j.value.ValueCodec ValueCodec} and {@link OneOf} semantics.
 *
 * <p>Optional wrappers are transparent when adapting to a concrete non-Optional
 * representation. Conversion to Optional targets maps their declared contents;
 * Java null becomes an empty wrapper. Untyped Object targets retain the source
 * representation, and raw conversion removes Optional layers recursively.
 */
public final class NodeMapper {

    private NodeMapper() {
    }

    /**
     * Returns a shallow copy of the given node.
     * <p>
     * Container nodes copy only the outer container; nested child values are shared.
     * For POJO/JOJO/JAJO representations, a new instance is created and direct field/item
     * values are transferred without deep recursion. Optional wrappers are transparent
     * to copying: their contents are shallow-copied and the wrapper is retained or
     * recreated as needed. Strings, numbers, booleans, primitive Optional wrappers,
     * and unrecognized values are returned unchanged.
     * {@code @NodeValue} types
     * use their registered value-copy hook. Map/List copies use the concrete
     * Java collection type; types with no supported construction path fail
     * instead of silently falling back to a different implementation.
     */
    @SuppressWarnings({"unchecked", "SuspiciousSystemArraycopy"})
    public static <T> T copy(T node) {
        if (node == null) return null;
        if (node instanceof WireValue) return node;

        if (node instanceof String || node instanceof Number || node instanceof Boolean) {
            return node;
        }

        Class<?> rawClazz = node.getClass();
        if (node instanceof Map) {
            if (rawClazz == LinkedHashMap.class) {
                for (Object value : ((Map<?, ?>) node).values()) NodeKind.requireObnt(value);
                return (T) new LinkedHashMap<>((Map<String, Object>) node);
            }
            for (Object value : ((Map<?, ?>) node).values()) NodeKind.requireObnt(value);
            ContainerInfo ci = TypeRegistry.registerTypeInfo(rawClazz).containerInfo;
            if (ci.externalNode != null) {
                return (T) ci.externalNode.copy(node);
            }
            Map<String, Object> map = (Map<String, Object>) ci.newContainer();
            map.putAll((Map<String, Object>) node);
            return (T) map;
        }
        if (node instanceof List) {
            if (rawClazz == ArrayList.class) {
                for (Object value : (List<?>) node) NodeKind.requireObnt(value);
                return (T) new ArrayList<>((List<Object>) node);
            }
            for (Object value : (List<?>) node) NodeKind.requireObnt(value);
            ContainerInfo ci = TypeRegistry.registerTypeInfo(rawClazz).containerInfo;
            if (ci.externalNode != null) {
                return (T) ci.externalNode.copy(node);
            }
            List<Object> list = (List<Object>) ci.newContainer();
            list.addAll((List<Object>) node);
            return (T) list;
        }

        if (rawClazz == JsonObject.class) {
            NodeWalker.forEachObject(node, (key, value) -> {});
            return (T) ((JsonObject) node).copy();
        }
        if (rawClazz == JsonArray.class) {
            NodeWalker.forEachArray(node, (index, value) -> {});
            return (T) ((JsonArray) node).copy();
        }
        if (node instanceof JsonArray) {
            PojoInfo pi = TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
            JsonArray jajo = (JsonArray) pi.requireCreatorInfo().forceNewPojo();
            NodeWalker.forEachArray(node, (index, value) -> {});
            jajo.addAll(node);
            return (T) jajo;
        }
        if (rawClazz.isArray()) {
            int len = Array.getLength(node);
            if (!rawClazz.getComponentType().isPrimitive()) {
                for (int i = 0; i < len; i++) NodeKind.requireObnt(Array.get(node, i));
            }
            Object arr = Array.newInstance(node.getClass().getComponentType(), len);
            System.arraycopy(node, 0, arr, 0, len);
            return (T) arr;
        }
        if (node instanceof Set) {
            for (Object value : (Set<?>) node) NodeKind.requireObnt(value);
            Set<Object> set = TypeRegistry.newSetContainer(rawClazz, 0, true);
            set.addAll((Set<Object>) node);
            return (T) set;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(rawClazz);
        if (ti.valueSet != null) {
            return (T) ti.valueSet.defaultInfo.valueCopy(node);
        }
        if (ti.externalNode != null) {
            JsonType jsonType = ti.externalNode.jsonType(node);
            if (jsonType == JsonType.OBJECT) {
                NodeWalker.forEachObject(node, (key, value) -> {});
            } else if (jsonType == JsonType.ARRAY) {
                NodeWalker.forEachArray(node, (index, value) -> {});
            }
            return (T) ti.externalNode.copy(node);
        }
        if (ti.pojoInfo != null) {
            PojoInfo pi = ti.pojoInfo;
            Map<String, Object> dynamic = pi.isJojo
                    ? InternalAccess.dynamicMembers((JsonObject) node) : null;
            int capacity = pi.gettableProperties.length
                    + (dynamic == null ? 0 : dynamic.size());
            CreatorInfo ci = pi.requireCreatorInfo();
            TypeRegistry.PojoCreationSession session =
                    new TypeRegistry.PojoCreationSession(ci, capacity);

            // POJO and JOJO share the same static-property/creator path.
            for (PropertyInfo property : pi.gettableProperties) {
                Object value = property.invokeGetter(node);
                NodeKind.requireObnt(value);
                int argIdx = ci.getArgIndexOrAlias(property.name);
                if (argIdx >= 0) {
                    session.acceptCtorArg(argIdx, value);
                } else if (property.settable) {
                    session.acceptProperty(property, value);
                }
            }

            // JOJO adds dynamic members without iterating over static properties
            // a second time or treating them as dynamic keys.
            if (dynamic != null) {
                for (Map.Entry<String, Object> entry : dynamic.entrySet()) {
                    NodeKind.requireObnt(entry.getValue());
                    session.acceptDynamic(entry.getKey(), entry.getValue());
                }
            }
            return (T) session.finish();
        }
        if (ti.optionalKind != null) {
            if (ti.optionalKind != NodeKind.OPTIONAL) return node;
            Object content = ((Optional<?>) node).orElse(null);
            NodeKind.requireObnt(content);
            Object copied = copy(content);
            return copied == content ? node : (T) Optional.ofNullable(copied);
        }

        return node;
    }

    /*
     * --------------------------------------------------------------
     * Direct Adaptation (to / as)
     * --------------------------------------------------------------
     */


    /**
     * Returns the string value of a string-shaped node without cross-type coercion.
     * Character and enum values use their textual representation. A node value
     * must use a String raw representation under the selected value format.
     */
    public static String toString(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof String) return (String) node;
        if (node instanceof Character) return node.toString();
        if (node instanceof Enum) return ((Enum<?>) node).name();

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            if (vi.rawClazz != String.class) {
                throw new NodeException("expected String raw type for '" + Types.name(node)
                        + "', but was '" + vi.rawClazz.getName() + "'");
            }
            return (String) vi.valueToRaw(node);
        }
        if (ti.externalNode != null) return ti.externalNode.toString(node);
        if (ti.optionalKind != null) {
            return toString(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected String, but was " + Types.name(node));
    }
    /**
     * Returns the textual representation of a scalar node using lenient coercion.
     * <p>
     * String, character, number, boolean, and enum values are supported.
     * Node values are interpreted through their selected value codec.
     * Object and array nodes are not stringified; use JSON binding for
     * serialization instead.
     *
     * @throws NodeException if the node is not a supported scalar
     */
    public static String asString(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof String) return (String) node;
        if (node instanceof Number || node instanceof Boolean || node instanceof Character) {
            return node.toString();
        }
        if (node instanceof Enum) {
            return ((Enum<?>) node).name();
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            return asString(vi.valueToRaw(node), config);
        }
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case STRING: return ti.externalNode.toString(node);
                case NUMBER: return ti.externalNode.toNumber(node).toString();
                case BOOLEAN: return ti.externalNode.toBoolean(node).toString();
                default: break;
            }
        }
        if (ti.optionalKind != null) {
            return asString(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("cannot convert node type '" + Types.name(node) + "' to String");
    }

    /**
     * Returns a Character from a single-character string representation.
     * Empty or multi-character strings are rejected.
     */
    public static Character toChar(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Character) return (Character) node;

        String s = toString(node, config);
        if (s == null) return null;
        if (s.length() != 1) {
            throw new NodeException("cannot convert to char: expected single-character string, but length was " + s.length());
        }
        return s.charAt(0);
    }

    /**
     * Returns the first character of the lenient string representation.
     * Returns {@code null} for an absent or empty string.
     */
    public static Character asChar(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Character) return (Character) node;

        String s = asString(node, config);
        return s != null && !s.isEmpty() ? s.charAt(0) : null;
    }

    /**
     * Resolves an enum constant by its exact name, using strict string semantics.
     * Numeric ordinals are not accepted.
     */
    public static <E extends Enum<E>> E toEnum(Object node, Class<E> enumClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(enumClazz, "enumClazz");
        if (node == null) return null;
        if (enumClazz.isInstance(node)) return enumClazz.cast(node);

        String s = toString(node, config);
        if (s == null) return null;
        try {
            return Enum.valueOf(enumClazz, s);
        } catch (IllegalArgumentException e) {
            throw new NodeException("cannot bind '" + s + "' to enum " + enumClazz.getName(), e);
        }
    }

    /**
     * Resolves an enum constant by name or by a numeric ordinal.
     * Numeric input (including numeric external nodes and value-codec raw values)
     * must be an exact, in-range integer. Numeric strings are treated as names,
     * not ordinals. Returns {@code null} for an unknown name or invalid ordinal.
     */
    public static <E extends Enum<E>> E asEnum(Object node, Class<E> enumClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(enumClazz, "enumClazz");
        if (node == null) return null;
        if (enumClazz.isInstance(node)) return enumClazz.cast(node);

        Object value = node;
        if (!(value instanceof Number) && !(value instanceof String)
                && !(value instanceof Character) && !(value instanceof Enum)) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(value.getClass());
            if (ti.valueSet != null) {
                ValueInfo vi = ti.requireValueInfo(config.valueFormat(value.getClass()));
                value = vi.valueToRaw(value);
            } else if (ti.externalNode != null && ti.externalNode.jsonType(value) == JsonType.NUMBER) {
                value = ti.externalNode.toNumber(value);
            } else if (ti.optionalKind != null) {
                return asEnum(Optionals.unwrap(value, ti.optionalKind), enumClazz, config);
            }
        }
        if (value instanceof Number) {
            Number number = (Number) value;
            if (!Numbers.isSemanticInteger(number)) return null;
            int ordinal;
            try {
                ordinal = Numbers.toInt(number);
            } catch (ArithmeticException e) {
                return null;
            }
            E[] values = enumClazz.getEnumConstants();
            return ordinal >= 0 && ordinal < values.length ? values[ordinal] : null;
        }

        String s = asString(value, config);
        if (s == null) return null;
        try {
            return Enum.valueOf(enumClazz, s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Returns the numeric value of a number-shaped node without coercion from
     * strings or booleans. The selected value codec must have a numeric raw type.
     */
    public static Number toNumber(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Number) return (Number) node;

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            if (!Number.class.isAssignableFrom(Types.box(vi.rawClazz))) {
                throw new NodeException("expected Number raw type for '" + Types.name(node)
                        + "', but was '" + vi.rawClazz.getName() + "'");
            }
            return (Number) vi.valueToRaw(node);
        }
        if (ti.externalNode != null) return ti.externalNode.toNumber(node);
        if (ti.optionalKind != null) {
            return toNumber(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected Number, but was " + Types.name(node));
    }

    /**
     * Returns a numeric value using lenient coercion: strings are parsed,
     * booleans map to 1/0, and enums map to their ordinal.
     * Invalid numeric text follows {@link Numbers#parseNumber(String)} semantics.
     */
    public static Number asNumber(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Number) return (Number) node;
        if (node instanceof Boolean) return (Boolean) node ? 1 : 0;
        if (node instanceof String || node instanceof Character) return Numbers.parseNumber(node.toString());
        if (node instanceof Enum) return ((Enum<?>) node).ordinal();

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            return asNumber(vi.valueToRaw(node), config);
        }
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case NUMBER: return ti.externalNode.toNumber(node);
                case BOOLEAN: return ti.externalNode.toBoolean(node) ? 1 : 0;
                case STRING: return Numbers.parseNumber(ti.externalNode.toString(node));
                default: break;
            }
        }
        if (ti.optionalKind != null) {
            return asNumber(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("cannot convert node type '" + Types.name(node) + "' to Number");
    }


    /**
     * Converts a node to a Long with strict type checking.
     */
    public static Long toLong(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toLong(n);
    }

    /**
     * Converts a node to a Long with flexible type conversion.
     */
    public static Long asLong(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toLong(n);
    }

    /**
     * Converts a node to an Integer with strict type checking.
     */
    public static Integer toInt(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toInt(n);
    }

    /**
     * Converts a node to an Integer with flexible type conversion.
     */
    public static Integer asInt(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toInt(n);
    }

    /**
     * Converts a node to a Short with strict type checking.
     */
    public static Short toShort(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toShort(n);
    }

    /**
     * Converts a node to a Short with flexible type conversion.
     */
    public static Short asShort(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toShort(n);
    }

    /**
     * Converts a node to Byte using strict conversion.
     */
    public static Byte toByte(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toByte(n);
    }

    /**
     * Converts a node to Byte using lenient conversion.
     */
    public static Byte asByte(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toByte(n);
    }

    /**
     * Converts a node to Double using strict conversion.
     */
    public static Double toDouble(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toDouble(n);
    }

    /**
     * Converts a node to Double using lenient conversion.
     */
    public static Double asDouble(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toDouble(n);
    }

    /**
     * Converts a node to Float using strict conversion.
     */
    public static Float toFloat(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toFloat(n);
    }

    /**
     * Converts a node to Float using lenient conversion.
     */
    public static Float asFloat(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toFloat(n);
    }

    /**
     * Converts a node to BigInteger using strict conversion.
     */
    public static BigInteger toBigInteger(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toBigInteger(n);
    }

    /**
     * Converts a node to BigInteger using lenient conversion.
     */
    public static BigInteger asBigInteger(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toBigInteger(n);
    }

    /**
     * Converts a node to BigDecimal using strict conversion.
     */
    public static BigDecimal toBigDecimal(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = toNumber(node, config);
        if (n == null) return null;
        return Numbers.toBigDecimal(n);
    }

    /**
     * Converts a node to BigDecimal using lenient conversion.
     */
    public static BigDecimal asBigDecimal(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Number n = asNumber(node, config);
        if (n == null) return null;
        return Numbers.toBigDecimal(n);
    }

    /**
     * Returns a boolean-shaped node without coercion from numbers or strings.
     * The selected value codec must use Boolean as its raw type.
     */
    public static Boolean toBoolean(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Boolean) return (Boolean) node;

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            if (Types.box(vi.rawClazz) != Boolean.class) {
                throw new NodeException("expected Boolean raw type for '" + Types.name(node)
                        + "', but was '" + vi.rawClazz.getName() + "'");
            }
            return (Boolean) vi.valueToRaw(node);
        }
        if (ti.externalNode != null) return ti.externalNode.toBoolean(node);
        if (ti.optionalKind != null) {
            return toBoolean(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected Boolean, but was " + Types.name(node));
    }

    /**
     * Returns a boolean using lenient coercion.
     * Accepted strings are true/false, yes/no, on/off, and 1/0 (ignoring case).
     * Numeric values must be exactly 0 or 1; fractions and overflow are rejected.
     */
    public static Boolean asBoolean(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Boolean) return (Boolean) node;
        if (node instanceof String || node instanceof Character) {
            String str = node.toString().toLowerCase(Locale.ROOT);
            if ("true".equals(str) || "yes".equals(str) || "on".equals(str) || "1".equals(str)) return true;
            if ("false".equals(str) || "no".equals(str) || "off".equals(str) || "0".equals(str)) return false;
            throw new NodeException("cannot convert String to Boolean: supported formats: true/false, yes/no, on/off, 1/0");
        }
        if (node instanceof Number) {
            Number n = (Number) node;
            if (Numbers.isSemanticInteger(n)) {
                if (Numbers.compare(n, 1) == 0) return true;
                if (Numbers.compare(n, 0) == 0) return false;
            }
            throw new NodeException("cannot convert Number '" + n + "' to Boolean: expected exactly 0 or 1");
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.valueSet != null) {
            ValueInfo vi = ti.requireValueInfo(config.valueFormat(node.getClass()));
            return asBoolean(vi.valueToRaw(node), config);
        }
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case BOOLEAN: return ti.externalNode.toBoolean(node);
                case NUMBER: return asBoolean(ti.externalNode.toNumber(node), config);
                case STRING: return asBoolean(ti.externalNode.toString(node), config);
                default: break;
            }
        }
        if (ti.optionalKind != null) {
            return asBoolean(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("cannot convert node type '" + Types.name(node) + "' to Boolean");
    }

    /**
     * Returns a {@link JsonObject} shallow representation of an object-shaped node.
     * An existing JsonObject is reused; a Map is copied into a new outer
     * container. POJO and external object members are also copied into a new
     * outer container; nested entry values are not recursively mapped.
     */
    @SuppressWarnings("unchecked")
    public static JsonObject toJsonObject(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof JsonObject) return (JsonObject) node;
        if (node instanceof Map) {
            JsonObject object = new JsonObject();
            NodeWalker.forEachObject(node, object::put);
            return object;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case OBJECT: {
                    JsonObject jo = new JsonObject();
                    NodeWalker.forEachObject(node, jo::put);
                    return jo;
                }
                default: throw new NodeException("expected object node, but was " + Types.name(node));

            }
        }
        if (ti.pojoInfo != null) {
            JsonObject jo = new JsonObject();
            for (PropertyInfo property : ti.pojoInfo.gettableProperties) {
                Object value = property.invokeGetter(node);
                NodeKind.requireObnt(value);
                jo.put(property.name, value);
            }
            return jo;
        }
        if (ti.optionalKind != null) {
            return toJsonObject(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns an object-shaped node as a Map with String keys.
     * <p>
     * Existing maps are reused. JsonObject values are projected into a
     * new outer map; other object representations are copied shallowly.
     * Child values are not recursively converted.
     *
     * <p>Map-backed object nodes must use String keys. This method does
     * not validate keys of existing maps at runtime.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> toMap(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Map) return (Map<String, Object>) node;
        if (node instanceof JsonObject) {
            Map<String, Object> map = new LinkedHashMap<>();
            NodeWalker.forEachObject(node, map::put);
            return map;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case OBJECT: {
                    Map<String, Object> map = new LinkedHashMap<>();
                    NodeWalker.forEachObject(node, map::put);
                    return map;
                }
                default: throw new NodeException("expected object node, but was " + Types.name(node));

            }
        }
        if (ti.pojoInfo != null) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (PropertyInfo property : ti.pojoInfo.gettableProperties) {
                Object value = property.invokeGetter(node);
                NodeKind.requireObnt(value);
                map.put(property.name, value);
            }
            return map;
        }
        if (ti.optionalKind != null) {
            return toMap(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns a Map whose values are adapted to the specified class.
     * <p>
     * Each immediate member value is adapted using strict direct
     * adaptation. Compatible nested values may be reused.
     *
     * <p>A null or Object.class value type selects the untyped shallow
     * Map representation, which may reuse the original map.
     * Map-backed object nodes must have String keys.
     */
    @SuppressWarnings("unchecked")
    public static <T> Map<String, T> toMap(Object node, Class<T> valueClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (valueClazz == null || valueClazz == Object.class) {
            return (Map<String, T>) toMap(node, config);
        }

        if (!(node instanceof Map) && !(node instanceof JsonObject)) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.externalNode != null && ti.externalNode.jsonType(node) == JsonType.NULL) {
                return null;
            }
            if (ti.optionalKind != null) {
                return toMap(Optionals.unwrap(node, ti.optionalKind), valueClazz, config);
            }
        }

        Map<String, T> map = new LinkedHashMap<>();
        NodeWalker.forEachObject(node, (k, v) -> map.put(k, to(v, valueClazz, config)));
        return map;
    }


    /**
     * Returns a {@link JsonArray} shallow representation of an array-shaped node.
     * Existing JsonArray instances are reused; Lists are copied into a new
     * outer container. Other array representations also produce a new outer
     * container, without recursively mapping child elements.
     */
    @SuppressWarnings("unchecked")
    public static JsonArray toJsonArray(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof JsonArray) return (JsonArray) node;
        if (node instanceof List) {
            JsonArray array = new JsonArray();
            NodeWalker.forEachArray(node, (index, value) -> array.add(value));
            return array;
        }
        if (node instanceof Set) {
            JsonArray ja = new JsonArray();
            NodeWalker.forEachArray(node, (index, value) -> ja.add(value));
            return ja;
        }
        if (node.getClass().isArray()) {
            JsonArray ja = new JsonArray();
            NodeWalker.forEachArray(node, (index, value) -> ja.add(value));
            return ja;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case ARRAY: {
                    JsonArray ja = new JsonArray();
                    NodeWalker.forEachArray(node, (index, value) -> ja.add(value));
                    return ja;
                }
                default: throw new NodeException("expected array node, but was " + Types.name(node));

            }
        }
        if (ti.optionalKind != null) {
            return toJsonArray(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns an array-shaped node as a {@code List<Object>}.
     * Existing Lists are reused. JsonArray follows {@link JsonArray#toList()}
     * snapshot semantics; other sources copy only their outer sequence.
     */
    @SuppressWarnings("unchecked")
    public static List<Object> toList(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof List) return (List<Object>) node;
        if (node instanceof JsonArray || node instanceof Set || node.getClass().isArray()) {
            List<Object> list = new ArrayList<>();
            NodeWalker.forEachArray(node, (index, value) -> list.add(value));
            return list;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case ARRAY: {
                    List<Object> list = new ArrayList<>();
                    NodeWalker.forEachArray(node, (index, value) -> list.add(value));
                    return list;
                }
                default: throw new NodeException("expected array node, but was " + Types.name(node));

            }
        }
        if (ti.optionalKind != null) {
            return toList(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Copies array elements into a List, applying strict direct adaptation to
     * each element. A null or Object.class component type uses the untyped
     * shallow List form, which may return the original List.
     */
    @SuppressWarnings("unchecked")
    public static <T> List<T> toList(Object node, Class<T> elementClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (elementClazz == null || elementClazz == Object.class) {
            return (List<T>) toList(node, config);
        }

        if (!(node instanceof List) && !(node instanceof JsonArray)
                && !(node instanceof Set) && !node.getClass().isArray()) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.externalNode != null && ti.externalNode.jsonType(node) == JsonType.NULL) {
                return null;
            }
            if (ti.optionalKind != null) {
                return toList(Optionals.unwrap(node, ti.optionalKind), elementClazz, config);
            }
        }

        List<T> list = new ArrayList<>();
        NodeWalker.forEachArray(node, (i, e) -> list.add(to(e, elementClazz, config)));
        return list;
    }

    /**
     * Returns array elements as {@code Object[]} without recursively mapping them.
     * Existing reference arrays are reused; primitive arrays are boxed into a new
     * array. Other indexed sources are shallowly copied into an Object array.
     */
    @SuppressWarnings("unchecked")
    public static Object[] toArray(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node.getClass().isArray()) {
            if (node.getClass().getComponentType().isPrimitive()) {
                int len = Array.getLength(node);
                Object[] arr = new Object[len];
                for (int i = 0; i < len; i++) {
                    arr[i] = Array.get(node, i); // Auto boxing
                }
                return arr;
            } else {
                return ((Object[]) node);
            }
        }
        if (node instanceof List || node instanceof JsonArray || node instanceof Set) {
            List<Object> values = new ArrayList<>();
            NodeWalker.forEachArray(node, (index, value) -> values.add(value));
            return values.toArray();
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case ARRAY: {
                    int len = ti.externalNode.sizeInArray(node);
                    Object[] arr = new Object[len];
                    NodeWalker.forEachArray(node, (i, e) -> arr[i] = e);
                    return arr;
                }
                default: throw new NodeException("expected array node, but was " + Types.name(node));

            }
        }
        if (ti.optionalKind != null) {
            return toArray(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns a typed reference array, adapting each element strictly.
     * Passing null or Object.class uses {@link #toArray(Object, NodeConfig)}.
     * Primitive component types must use {@link #to(Object, Class, NodeConfig)}
     * with an array class such as {@code int[].class} instead.
     */
    @SuppressWarnings("unchecked")
    public static <T> T[] toArray(Object node, Class<T> componentClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (componentClazz == null || componentClazz == Object.class) {
            return (T[]) toArray(node, config);
        }
        if (componentClazz.isPrimitive()) {
            throw new IllegalArgumentException("primitive array component is not supported by toArray: "
                    + componentClazz.getName());
        }

        if (!(node instanceof List) && !(node instanceof JsonArray)
                && !(node instanceof Set) && !node.getClass().isArray()) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.externalNode != null && ti.externalNode.jsonType(node) == JsonType.NULL) {
                return null;
            }
            if (ti.optionalKind != null) {
                return toArray(Optionals.unwrap(node, ti.optionalKind), componentClazz, config);
            }
        }

        int len = NodeWalker.sizeInArray(node);
        T[] arr = (T[]) Array.newInstance(componentClazz, len);
        NodeWalker.forEachArray(node, (i, e) -> arr[i] = to(e, componentClazz, config));
        return arr;
    }

    /**
     * Returns an array-shaped node as a Set with shallowly retained elements.
     * Existing Sets are reused. Other sources are copied into a LinkedHashSet,
     * removing duplicates while preserving encounter order.
     */
    @SuppressWarnings("unchecked")
    public static Set<Object> toSet(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Set) return (Set<Object>) node;
        if (node instanceof List || node instanceof JsonArray || node.getClass().isArray()) {
            Set<Object> set = new LinkedHashSet<>();
            NodeWalker.forEachArray(node, (index, value) -> set.add(value));
            return set;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case NULL: return null;
                case ARRAY: {
                    Set<Object> set = new LinkedHashSet<>();
                    NodeWalker.forEachArray(node, (i, e) -> set.add(e));
                    return set;
                }
                default: throw new NodeException("expected array node, but was " + Types.name(node));

            }
        }
        if (ti.optionalKind != null) {
            return toSet(Optionals.unwrap(node, ti.optionalKind), config);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Copies array elements into a Set, applying strict direct adaptation to
     * each element. A null or Object.class component type uses the untyped
     * shallow Set form, which may return the original Set.
     */
    @SuppressWarnings("unchecked")
    public static <T> Set<T> toSet(Object node, Class<T> elementClazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (elementClazz == null || elementClazz == Object.class) {
            return (Set<T>) toSet(node, config);
        }

        if (!(node instanceof List) && !(node instanceof JsonArray)
                && !(node instanceof Set) && !node.getClass().isArray()) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.externalNode != null && ti.externalNode.jsonType(node) == JsonType.NULL) {
                return null;
            }
            if (ti.optionalKind != null) {
                return toSet(Optionals.unwrap(node, ti.optionalKind), elementClazz, config);
            }
        }

        Set<T> set = new LinkedHashSet<>();
        NodeWalker.forEachArray(node, (i, e) -> set.add(to(e, elementClazz, config)));
        return set;
    }


    /**
     * Adapts a node to the requested target class.
     * <p>
     * Compatible nodes are reused. Scalar adaptation is strict or lenient
     * according to the requested mode. Java arrays apply the same mode to
     * their elements.
     * <p>
     * Standard object and array representations use direct adaptation.
     * Concrete POJO, JOJO, JAJO, and specialized container targets fall
     * back to structural mapping without forcing a deep copy.
     *
     * <p>Node values are not implicitly expanded into object or array
     * structures through their value codecs. Optional targets apply the requested
     * scalar adaptation mode to their contents before wrapping.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object _adapt(Object node, Class<?> targetClazz, boolean lenient, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        if (targetClazz == Object.class) return node;
        if (node == null) return NodeMapper.convert(null, targetClazz, false, config);
        if (targetClazz.isInstance(node)) return node;

        Class<?> toBoxed = Types.box(targetClazz);
        if (toBoxed == String.class) {
            return lenient ? asString(node, config) : toString(node, config);
        }
        if (toBoxed == Boolean.class) {
            return lenient ? asBoolean(node, config) : toBoolean(node, config);
        }
        if (Number.class.isAssignableFrom(toBoxed)) {
            Number n = lenient ? asNumber(node, config) : toNumber(node, config);
            return n == null ? null : Numbers.to(n, toBoxed);
        }
        if (toBoxed == Character.class) {
            return lenient ? asChar(node, config) : toChar(node, config);
        }
        if (targetClazz.isEnum()) {
            return lenient ? asEnum(node, (Class<? extends Enum>) targetClazz, config)
                    : toEnum(node, (Class<? extends Enum>) targetClazz, config);
        }

        if (targetClazz == Map.class) return toMap(node, config);
        if (targetClazz == JsonObject.class) return toJsonObject(node, config);
        if (targetClazz == List.class) return toList(node, config);
        if (targetClazz == JsonArray.class) return toJsonArray(node, config);
        if (targetClazz == Set.class) return toSet(node, config);

        if (targetClazz.isArray()) {
            if (!(node instanceof List) && !(node instanceof JsonArray)
                    && !(node instanceof Set) && !node.getClass().isArray()) {
                TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
                if (ti.externalNode != null && ti.externalNode.jsonType(node) == JsonType.NULL) {
                    return null;
                }
                if (ti.optionalKind != null) {
                    return _adapt(Optionals.unwrap(node, ti.optionalKind), targetClazz, lenient, config);
                }
            }

            Class<?> componentClazz = targetClazz.getComponentType();
            int len = NodeWalker.sizeInArray(node);
            Object arr = Array.newInstance(componentClazz, len);
            NodeWalker.forEachArray(node, (i, e) ->
                    Array.set(arr, i, _adapt(e, componentClazz, lenient, config)));
            return arr;
        }

        NodeKind targetKind = Optionals.kindOf(targetClazz);
        if (targetKind != null) {
            NodeKind sourceKind = NodeKind.of(node);
            if (sourceKind.isNull()) {
                return Optionals.wrap(null, targetKind);
            }
            Object sourceContent = sourceKind.isOptional() ? Optionals.unwrap(node, sourceKind) : node;
            Object targetContent = _adapt(sourceContent,
                    Types.rawBox(Optionals.contentType(targetClazz, targetKind)), lenient, config);
            return Optionals.wrap(targetContent, targetKind);
        }

        return NodeMapper.convert(node, targetClazz, false, config);
    }

    /**
     * Adapts a node to the requested class using strict scalar semantics.
     * <p>
     * Compatible values may be reused. Standard node containers use direct
     * adaptation; other supported concrete targets may use structural mapping
     * without forcing a deep copy.
     *
     * @throws NullPointerException if clazz or config is null
     */
    @SuppressWarnings("unchecked")
    public static <T> T to(Object node, Class<T> clazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(clazz, "clazz");
        return (T) _adapt(node, clazz, false, config);
    }

    /**
     * Adapts a node to the requested class using lenient scalar semantics.
     * <p>
     * Leniency applies to the requested scalar value, not recursively to POJO
     * properties or other nested members. Structural targets use the same
     * mapping semantics as {@link #to(Object, Class, NodeConfig)}.
     * An invalid enum name or ordinal returns null; other invalid coercions
     * may throw an exception.
     *
     * @throws NullPointerException if clazz or config is null
     */
    @SuppressWarnings("unchecked")
    public static <T> T as(Object node, Class<T> clazz, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(clazz, "clazz");
        return (T) _adapt(node, clazz, true, config);
    }

    /*
     * --------------------------------------------------------------
     * Structural Conversion (convert / convertToRaw)
     * --------------------------------------------------------------
     */


    /**
     * Converts a node to a declared class or generic target type. When
     * {@code deepCopy} is true, supported nested structures are copied;
     * otherwise compatible values can be reused. Optional targets convert their
     * declared content types; an explicit null becomes an empty wrapper.
     * Missing object members are not treated as explicit nulls.
     * Binding failures can carry a node path to the value that could not be converted.
     */
    public static Object convert(Object node, Type type, boolean deepCopy, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(type, "type");
        Asserts.notNull(config, "config");
        try {
            Class<?> rawBox = Types.rawBox(type);
            return _convert(node, type, rawBox, null, deepCopy, PathSegment.Root.INSTANCE, config);
        } catch (BindingException e) {
            throw e;
        } catch (Exception e) {
            throw new BindingException("failed to convert node from '" + Types.name(node) +
                    "' to '" + type.getTypeName() + "'", e);
        }
    }

    /** Converts a buffered node using explicit member-level OneOf metadata. */
    public static Object convertOneOf(Object node, OneOfInfo info, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        return _convertOneOf(node, info.clazz, info, false, PathSegment.Root.INSTANCE, config);
    }

    /**
     * Encodes a single codec-backed value using the selected configuration format.
     * Optional wrappers are transparent; empty wrappers become Java null.
     * All other nodes (including Character, Enum, native external nulls/scalars
     * and unknown representations) retain their original representation. Map/List encodings
     * and structural nodes are returned without traversal or copying.
     */
    public static Object toValueRaw(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        return toValueRaw(node, null, null, config);
    }

    /**
     * Converts a single node to ValueRaw. An explicit property codec takes
     * precedence over the type-level format; null selects the default conversion.
     * Optional wrappers are transparent, and unknown values retain their identity.
     * When out is non-null, records the returned value in out.node and the
     * resolved kind in out.kind, including for atomic Map/List codec encodings.
     * Other fields, including presence, are not changed, except that the absence
     * sentinel clears node/presence and records MISSING.
     */
    public static Object toValueRaw(Object node, ValueInfo codec, NodeWalker.Access out,
                                    NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(config, "config");
        while (node != null) {
            if (codec != null) {
                if (node == NodeWalker.MISSING) return out == null ? node : out.missingValueRaw();
                Object raw = codec.valueToRaw(node);
                if (out != null && codec.nodeKind == NodeKind.UNKNOWN) {
                    throw new NodeException("unsupported ValueCodec raw type " + Types.name(node));
                }
                return _valueRaw(raw, codec.nodeKind, out);
            }
            Class<?> clazz = node.getClass();
            if (clazz == String.class) return _valueRaw(node, NodeKind.VALUE_STRING, out);
            if (clazz == Boolean.class) return _valueRaw(node, NodeKind.VALUE_BOOLEAN, out);
            if (node instanceof Number) return _valueRaw(node, NodeKind.VALUE_NUMBER, out);
            if (clazz == Character.class) return _valueRaw(node, NodeKind.VALUE_STRING_CHARACTER, out);
            if (node instanceof Enum) return _valueRaw(node, NodeKind.VALUE_STRING_ENUM, out);
            if (node instanceof Map || node instanceof List || node instanceof JsonObject
                    || node instanceof JsonArray || clazz.isArray() || node instanceof Set) {
                return out == null ? node : _valueRaw(node, NodeKind.plainOf(clazz), out);
            }

            if (clazz == Object.class && node == NodeWalker.MISSING) {
                return out == null ? node : out.missingValueRaw();
            }
            TypeInfo ti = TypeRegistry.registerTypeInfo(clazz);
            if (ti.valueSet != null) {
                codec = ti.requireValueInfo(config.valueFormat(clazz));
                continue;
            }
            if (ti.oneOfInfo != null) return _valueRaw(node, NodeKind.UNKNOWN, out);
            if (ti.externalNode != null) {
                return _valueRaw(node, ti.externalNode.nodeKind(node), out);
            }
            if (ti.pojoInfo != null) return _valueRaw(node, NodeKind.OBJECT_POJO, out);
            if (ti.optionalKind != null) {
                node = Optionals.unwrap(node, ti.optionalKind);
                continue;
            }
            return _valueRaw(node, NodeKind.UNKNOWN, out);
        }
        return _valueRaw(null, NodeKind.VALUE_NULL, out);
    }

    private static Object _valueRaw(Object raw, NodeKind kind, NodeWalker.Access out) {
        NodeKind.requireObnt(raw);
        if (out != null) {
            out.node = raw;
            out.kind = kind;
        }
        return raw;
    }

    /**
     * Converts a node to its raw JSON-compatible representation using the
     * supplied runtime config. Optional wrappers are recursively unwrapped,
     * with empty wrappers represented as Java null.
     *
     * <p>Object nodes become maps, array nodes become lists, and node values
     * are converted through their configured value codecs.
     */
    public static Object convertToRaw(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(config, "config");
        return _convertToRaw(node, PathSegment.Root.INSTANCE, config);
    }


    /**
     * Internal conversion with path support.
     */
    private static Object _convert(Object node, Type toType, Class<?> toBoxed,
                                   TypeInfo ti, boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        return _convert(node, toType, toBoxed, ti, deepCopy, ps, config, null);
    }

    @SuppressWarnings("unchecked")
    private static Object _convert(Object node, Type toType, Class<?> toBoxed,
                                   TypeInfo ti, boolean deepCopy, PathSegment ps, NodeConfig config,
                                   String consumedDiscriminator) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        try {
            if (node == null) {
                // Avoid a registry lookup on the null fast path.
                if (ti != null) {
                    return ti.optionalKind == null ? null : Optionals.wrap(null, ti.optionalKind);
                }
                NodeKind optionalKind = Optionals.kindOf(toBoxed);
                return optionalKind == null ? null : Optionals.wrap(null, optionalKind);
            }

            if (toBoxed == Object.class) {
                return deepCopy ? _deepCopy(node, toType, toBoxed, ps, config) : node;
            }

            // Resolve unknown metadata before identity so class-level OneOf also
            // applies when the source already implements the declared target type.
            if (ti == null) ti = TypeRegistry.registerTypeInfo(toBoxed);
            if (ti.oneOfInfo != null) {
                return _convertOneOf(node, toBoxed, ti.oneOfInfo, deepCopy, ps, config);
            }

            // Compatible values can only be returned as-is when the target has no
            // generic structure to honor. Parameterized containers/POJOs still need
            // traversal so their declared element/member types are converted.
            if (toBoxed.isInstance(node) && !Types.hasGenericStructure(toType)) {
                return deepCopy ? _deepCopy(node, toType, toBoxed, ps, config) : node;
            }

            if (ti.valueSet != null) {
                return _convertValue(node, toBoxed, ti.valueSet, deepCopy, ps, config);
            }
            // Map/List classification wins over an external adapter. Only
            // nonconstructible containers may retain an adapter for native conversion/copy.
            if (ti.containerInfo != null && ti.containerInfo.externalNode != null
                    && (Map.class.isAssignableFrom(toBoxed) || List.class.isAssignableFrom(toBoxed))) {
                return _convertExternal(node, toBoxed, ti.containerInfo.externalNode, deepCopy, ps, config);
            }
            if (ti.externalNode != null) {
                return _convertExternal(node, toBoxed, ti.externalNode, deepCopy, ps, config);
            }

            if (ti.optionalKind != null) {
                return _convertOptional(node, toType, ti.optionalKind, deepCopy, ps, config);
            }
            // Dispatch on the source representation for plain and unregistered targets.
            if (node instanceof String) {
                return _convertString(node.toString(), toBoxed, ps);
            }

            if (node instanceof Number) {
                if (Number.class.isAssignableFrom(toBoxed)) {
                    return Numbers.to((Number) node, toBoxed);
                }
                throw new BindingException("cannot convert node from '" +
                        Types.name(node) + "' to '" + toType + "'", ps);
            }

            if (node instanceof Boolean) {
                if (toBoxed == Boolean.class) {
                    return node;
                }
                throw new BindingException("cannot convert node from '" +
                        Types.name(node) + "' to '" + toType + "'", ps);
            }

            if (node instanceof Character) {
                return _convertString(node.toString(), toBoxed, ps);
            }

            if (node instanceof Enum) {
                return _convertString(((Enum<?>) node).name(), toBoxed, ps);
            }

            if (node instanceof Map) {
                return _convertFromObjectEntries(
                        ((Map<String, Object>) node).entrySet(), ((Map<?, ?>) node).size(),
                        false, "Map", toBoxed, toType, deepCopy, ps, config, consumedDiscriminator);
            }

            if (node instanceof List) {
                return _convertFromIndexedSource(node, null, "List",
                        toBoxed, toType, deepCopy, ps, config);
            }

            if (node instanceof JsonObject) {
                JsonObject jo = (JsonObject) node;
                return _convertFromObjectEntries(jo.entrySet(), jo.size(),
                        false, "JsonObject", toBoxed, toType, deepCopy, ps, config, consumedDiscriminator);
            }

            if (node instanceof JsonArray) {
                return _convertFromIndexedSource(node, null, "JsonArray",
                        toBoxed, toType, deepCopy, ps, config);
            }

            if (node.getClass().isArray()) {
                return _convertFromIndexedSource(node, null, "Array",
                        toBoxed, toType, deepCopy, ps, config);
            }

            if (node instanceof Set) {
                return _convertFromSet((Set<Object>) node,
                        toBoxed, toType, deepCopy, ps, config);
            }

            TypeInfo sourceTi = TypeRegistry.registerTypeInfo(node.getClass());
            if (sourceTi.externalNode != null) {
                return _convertFromExternal(node, sourceTi.externalNode,
                        toBoxed, toType, deepCopy, ps, config, consumedDiscriminator);
            }

            PojoInfo sourceInfo = sourceTi.pojoInfo;
            if (sourceInfo != null) {
                return _convertFromPojo(node, sourceInfo,
                        toBoxed, toType, deepCopy, ps, config, consumedDiscriminator);
            }

            if (sourceTi.optionalKind != null) {
                return _convert(Optionals.unwrap(node, sourceTi.optionalKind), toType, toBoxed,
                        ti, deepCopy, ps, config, consumedDiscriminator);
            }
            throw new BindingException("cannot convert node from '" +
                    Types.name(node) + "' to '" + toType + "'", ps);
        } catch (BindingException e) {
            throw e;
        } catch (Exception e) {
            throw new BindingException("cannot convert node from '" +
                    Types.name(node) + "' to '" + toType + "'", ps, e);
        }
    }


    /**
     * Maps one target wrapper layer. Recursive conversion honors nested target
     * types and preserves the path because wrappers do not introduce a JSON segment.
     */
    private static Object _convertOptional(Object node, Type type, NodeKind targetKind,
                                           boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        NodeKind sourceKind = NodeKind.of(node);
        if (sourceKind.isNull()) {
            return Optionals.wrap(null, targetKind);
        }
        Object content = sourceKind.isOptional() ? Optionals.unwrap(node, sourceKind) : node;
        if (content == null) {
            return Optionals.wrap(null, targetKind);
        }
        Type contentType = Optionals.contentType(type, targetKind);
        Object converted = _convert(content, contentType, Types.rawBox(contentType), null, deepCopy, ps, config);
        return Optionals.wrap(converted, targetKind);
    }

    /**
     * Auto-selects a value codec by the raw JSON shape during mapping.
     * Explicit property codecs still call the ValueInfo overload below.
     */
    private static Object _convertValue(Object node, Class<?> toBoxed,
                                        ValueSet set,
                                        boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        if (node == null) return null;
        String preferred = config.valueFormat(toBoxed);
        if (toBoxed.isInstance(node)) {
            return deepCopy ? set.forWrite(preferred).valueCopy(node) : node;
        }

        Object raw = node;
        if (!(node instanceof String || node instanceof Number || node instanceof Boolean
                || node instanceof Map || node instanceof List)) {
            TypeInfo sourceInfo = TypeRegistry.registerTypeInfo(node.getClass());
            if (sourceInfo.valueSet != null) {
                ValueInfo source = sourceInfo.requireValueInfo(
                        config.valueFormat(node.getClass()));
                raw = source.valueToRaw(node);
            } else if (sourceInfo.externalNode != null) {
                raw = _convertToRaw(node, ps, config);
                if (raw == null) return null;
            } else if (sourceInfo.optionalKind != null) {
                return _convertValue(Optionals.unwrap(node, sourceInfo.optionalKind), toBoxed, set, deepCopy, ps, config);
            }
        }
        JsonType shape = NodeKind.plainOf(raw.getClass()).jsonType();
        ValueInfo selected = set.selectForRead(shape, preferred);
        return selected.rawToValue(raw);
    }

    private static Object _convertValue(Object node, Class<?> toBoxed, ValueInfo target,
                                        boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (toBoxed.isInstance(node)) {
            return deepCopy ? target.valueCopy(node) : node;
        }
        // Raw scalar inputs are the common ValueCodec path. Avoid metadata
        // lookups for them; ValueInfo enforces the declared raw type.
        if (node instanceof String || node instanceof Number || node instanceof Boolean) {
            return target.rawToValue(node);
        }

        TypeInfo sourceInfo = TypeRegistry.registerTypeInfo(node.getClass());
        Object raw = node;
        if (sourceInfo.valueSet != null) {
            ValueInfo source = sourceInfo.requireValueInfo(
                    config.valueFormat(node.getClass()));
            raw = source.valueToRaw(node);
        } else if (sourceInfo.externalNode != null) {
            raw = _convertToRaw(node, ps, config);
        } else if (sourceInfo.optionalKind != null) {
            return _convertValue(Optionals.unwrap(node, sourceInfo.optionalKind), toBoxed, target, deepCopy, ps, config);
        }
        return target.rawToValue(raw);
    }


    private static Object _convertFromExternal(Object node, ExternalNode<Object, Object> external,
                                               Class<?> toBoxed, Type type, boolean deepCopy,
                                               PathSegment ps, NodeConfig config, String consumedDiscriminator) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        switch (external.jsonType(node)) {
            case NULL:
                return _convert(null, type, toBoxed, null, deepCopy, ps, config);
            case STRING:
                return _convert(external.toString(node), type, toBoxed, null, deepCopy, ps, config);
            case NUMBER:
                return _convert(external.toNumber(node), type, toBoxed, null, deepCopy, ps, config);
            case BOOLEAN:
                return _convert(external.toBoolean(node), type, toBoxed, null, deepCopy, ps, config);
            case OBJECT:
                return _convertFromObjectEntries(external.entrySetInObject(node),
                        external.sizeInObject(node), true,
                        "External object", toBoxed, type, deepCopy, ps, config, consumedDiscriminator);
            case ARRAY:
                return _convertFromIndexedSource(node, external, "External array",
                        toBoxed, type, deepCopy, ps, config);
            default:
                throw new BindingException("unsupported external node type '" + Types.name(node) + "'", ps);
        }
    }

    /**
     * Constructs the target's native representation without intermediate JSON trees.
     * Standard Java/OBNT containers are handled before external adapters.
     */
    private static Object _convertExternal(Object node, Class<?> toBoxed,
                                           ExternalNode<Object, Object> target,
                                           boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        try {
            Object result;
            if (node == null) return null;
            if (target.nodeType().isInstance(node)) {
                if (!toBoxed.isInstance(node) && target.jsonType(node) == JsonType.NULL) return null;
                result = deepCopy ? target.deepCopy(node) : node;
            } else if (node instanceof String || node instanceof Number || node instanceof Boolean) {
                result = target.createValueNode(node);
            } else if (node instanceof Character) {
                result = target.createValueNode(node.toString());
            } else if (node instanceof Enum) {
                result = target.createValueNode(((Enum<?>) node).name());
            } else if (node instanceof Map || node instanceof JsonObject
                    || node instanceof List || node instanceof JsonArray
                    || node.getClass().isArray() || node instanceof Set) {
                result = _convertExternalContainer(node, toBoxed, target, deepCopy, ps, config);
            } else {
                TypeInfo sourceInfo = TypeRegistry.registerTypeInfo(node.getClass());
                if (sourceInfo.valueSet != null) {
                    ValueInfo info = sourceInfo.requireValueInfo(config.valueFormat(node.getClass()));
                    return _convertExternal(info.valueToRaw(node), toBoxed, target, deepCopy, ps, config);
                }

                ExternalNode<Object, Object> sourceExternal = sourceInfo.externalNode;
                if (sourceExternal != null) {
                    switch (sourceExternal.jsonType(node)) {
                        case NULL:
                            return null;
                        case STRING:
                            result = target.createValueNode(sourceExternal.toString(node));
                            break;
                        case NUMBER:
                            result = target.createValueNode(sourceExternal.toNumber(node));
                            break;
                        case BOOLEAN:
                            result = target.createValueNode(sourceExternal.toBoolean(node));
                            break;
                        case OBJECT:
                        case ARRAY:
                            result = _convertExternalContainer(node, toBoxed, target, deepCopy, ps, config);
                            break;
                        default:
                            throw new BindingException("unsupported external node type '" + Types.name(node) + "'", ps);
                    }
                } else if (sourceInfo.pojoInfo != null) {
                    result = _convertExternalContainer(node, toBoxed, target, deepCopy, ps, config);
                } else if (sourceInfo.optionalKind != null) {
                    return _convertExternal(Optionals.unwrap(node, sourceInfo.optionalKind), toBoxed, target, deepCopy, ps, config);
                } else {
                    throw new BindingException("unsupported node type '" + Types.name(node) + "'", ps);
                }
            }
            return _requireExternalTarget(result, toBoxed, ps);
        } catch (BindingException e) {
            throw e;
        } catch (Exception e) {
            throw new BindingException("cannot convert node from '" + Types.name(node)
                    + "' to external type '" + toBoxed.getName() + "'", ps, e);
        }
    }

    private static Object _convertExternalContainer(Object source, Class<?> toBoxed,
                                                    ExternalNode<Object, Object> target,
                                                    boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(source);
        Class<?> childType = Types.rawBox(target.childType());
        switch (JsonType.of(source)) {
            case OBJECT: {
                Object result = target.createObjectNode(toBoxed);
                NodeWalker.forEachObject(source, (name, value) ->
                        target.putInObject(result, name, _convert(value, childType, childType,
                                null, deepCopy, ps, config)));
                return result;
            }
            case ARRAY: {
                Object result = target.createArrayNode(toBoxed);
                NodeWalker.forEachArray(source, (index, value) ->
                        target.addInArray(result, _convert(value, childType, childType,
                                null, deepCopy, ps, config)));
                return result;
            }
            default:
                throw new BindingException("expected object or array node, but was " + Types.name(source), ps);
        }
    }

    private static Object _requireExternalTarget(Object result, Class<?> toBoxed, PathSegment ps) {
        NodeKind.requireObnt(result);
        if (!toBoxed.isInstance(result)) {
            throw new BindingException("native node does not match target type '"
                    + toBoxed.getName() + "'", ps);
        }
        return result;
    }

    private static Object _convertOneOf(Object node, Class<?> toBoxed,
                                        OneOfInfo oneOfInfo, boolean deepCopy, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        LazyTypeInfo target;
        if (oneOfInfo.hasDiscriminator && oneOfInfo.scope != OneOf.Scope.CURRENT) {
            throw new BindingException("oneOf scope '" + oneOfInfo.scope + "' is not supported", ps);
        }

        NodeKind nodeKind = NodeKind.of(node);
        if (nodeKind.isOptional()) {
            Object content = Optionals.unwrap(node, nodeKind);
            return content == null ? null : _convertOneOf(content, toBoxed, oneOfInfo, deepCopy, ps, config);
        }
        if (nodeKind.isValueCodec()) {
            // An already-bound mapped subtype needs no raw shape/discriminator
            // selection. Other bound values must not be implicitly encoded.
            for (OneOfCase candidate : oneOfInfo.cases) {
                if (candidate.type().isInstance(node)) {
                    return deepCopy
                            ? _deepCopy(node, candidate.type(), candidate.type(), ps, config)
                            : node;
                }
            }
            if (oneOfInfo.onNoMatch == OneOf.OnNoMatch.RETURN_NULL) return null;
            throw new BindingException("oneOf mapping does not support ValueCodec type '"
                    + node.getClass().getName() + "' for type '" + toBoxed.getName() + "'", ps);
        }

        JsonType jsonType = nodeKind.jsonType();
        if (oneOfInfo.hasDiscriminator) {
            if (!jsonType.isObject()) {
                if (oneOfInfo.onNoMatch == OneOf.OnNoMatch.RETURN_NULL) {
                    return null;
                }
                throw new BindingException("node must be a JSON object, when OneOf has a CURRENT discriminator", ps);
            }

            Object discriminatorValue;
            if (!oneOfInfo.discriminatorKey.isEmpty()) {
                discriminatorValue = NodeWalker.getInObject(node, oneOfInfo.discriminatorKey);
            } else if (!oneOfInfo.discriminatorPath.isEmpty()) {
                discriminatorValue = oneOfInfo.compiledPath.getNode(node);
            } else {
                discriminatorValue = null;
            }

            // Strings already have the canonical discriminator representation.
            while (discriminatorValue != null && !(discriminatorValue instanceof String)) {
                NodeKind optionalKind = Optionals.kindOf(discriminatorValue.getClass());
                if (optionalKind != null) {
                    discriminatorValue = Optionals.unwrap(discriminatorValue, optionalKind);
                    continue;
                }
                TypeInfo discriminatorTi = TypeRegistry.registerTypeInfo(discriminatorValue.getClass());
                if (discriminatorTi.externalNode != null) {
                    discriminatorValue = _convertToRaw(discriminatorValue, ps, config);
                }
                break;
            }

            if (discriminatorValue == null) {
                if (oneOfInfo.onNoMatch == OneOf.OnNoMatch.RETURN_NULL) {
                    return null;
                }
                throw new BindingException("not found value for discriminator "
                        + (oneOfInfo.keyDiscriminator
                        ? "key '" + oneOfInfo.discriminatorKey
                        : "path '" + oneOfInfo.discriminatorPath) + "'", ps);
            }

            target = oneOfInfo.lazyTypeInfoByWhen(discriminatorValue);
            if (target == null) {
                if (oneOfInfo.onNoMatch == OneOf.OnNoMatch.RETURN_NULL) {
                    return null;
                }
                throw new BindingException("oneOf discriminator has no matching mapping: value='" +
                        discriminatorValue + "'", ps);
            }
        } else {
            target = oneOfInfo.lazyTypeInfoByJsonType(jsonType);
            if (target == null) {
                if (oneOfInfo.onNoMatch == OneOf.OnNoMatch.RETURN_NULL) {
                    return null;
                }
                throw new BindingException("oneOf mapping does not support jsonType=" + jsonType +
                        " for type '" + toBoxed.getName() + "'", ps);
            }
        }

        // A virtual key is exempt only from the selected object's unknown-property check.
        // Declared properties and dynamic JOJO members still follow their ordinary binding path.
        String consumedDiscriminator = !config.allowUnknownProperties && oneOfInfo.keyDiscriminator
                ? oneOfInfo.discriminatorKey : null;
        return _convert(node, target.clazz, Types.rawBox(target.clazz), target.get(), deepCopy, ps, config,
                consumedDiscriminator);
    }

    /**
     * Internal deep structural copy with path support.
     */
    @SuppressWarnings("unchecked")
    private static Object _deepCopy(Object node, Type toType, Class<?> toBoxed, PathSegment ps,
                                    NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        try {
            if (node == null) return null;

            /*
             * Target representation differs from the runtime value.
             *
             * In that case this is no longer a pure copy: let conversion
             * establish the requested target representation first.
             */
            if (toBoxed != Object.class && !toBoxed.isInstance(node)) {
                return _convert(node, toType, toBoxed, null, true, ps, config);
            }

            Class<?> nodeClazz = node.getClass();
            /*
             * Immutable JSON scalar values.
             */
            if (nodeClazz == String.class || nodeClazz == Boolean.class ||
                    nodeClazz == Integer.class || nodeClazz == Long.class ||
                    nodeClazz == Double.class || nodeClazz == Float.class ||
                    nodeClazz == Short.class || nodeClazz == Byte.class) {
                return node;
            }

            TypeInfo ti = TypeRegistry.registerTypeInfo(nodeClazz);

            if (ti.valueSet != null) {
                String valueFormat = config.valueFormat(nodeClazz);
                ValueInfo valueInfo = ti.requireValueInfo(valueFormat);
                return valueInfo.valueCopy(node);
            }
            /*
             * Map.
             */
            if (node instanceof Map) {
                Map<String, Object> src = (Map<String, Object>) node;
                if (ti.containerInfo != null && ti.containerInfo.externalNode != null) {
                    return ti.containerInfo.externalNode.deepCopy(node);
                }
                Map<String, Object> target = TypeRegistry.newMapContainer(nodeClazz, src.size(), false);
                Type valueType = Types.resolveTypeArgument(toType, Map.class, 1);
                Class<?> valueBoxed = Types.rawBox(valueType);
                for (Map.Entry<String, Object> entry : src.entrySet()) {
                    PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                    target.put(entry.getKey(), _deepCopy(entry.getValue(), valueType, valueBoxed, cps, config));
                }
                return target;
            }

            /*
             * List.
             */
            if (node instanceof List) {
                List<Object> src = (List<Object>) node;
                if (ti.containerInfo != null && ti.containerInfo.externalNode != null) {
                    return ti.containerInfo.externalNode.deepCopy(node);
                }
                List<Object> target = TypeRegistry.newListContainer(nodeClazz, src.size(), false);
                Type elemType = Types.resolveTypeArgument(toType, List.class, 0);
                Class<?> elemBoxed = Types.rawBox(elemType);

                int i = 0;
                for (Object value : src) {
                    PathSegment cps = new PathSegment.Index(ps, i++);
                    target.add(_deepCopy(value, elemType, elemBoxed, cps, config));
                }
                return target;
            }

            /*
             * Plain JsonObject.
             *
             * JOJO is handled together with normal POJOs below.
             */
            if (nodeClazz == JsonObject.class) {
                JsonObject src = (JsonObject) node;
                JsonObject target = new JsonObject();
                src.forEach((key, value) -> {
                    PathSegment cps = new PathSegment.Name(ps, key);
                    target.put(key, _deepCopy(value, Object.class, Object.class, cps, config));
                });
                return target;
            }

            /*
             * JsonArray / JAJO.
             */
            if (node instanceof JsonArray) {
                JsonArray src = (JsonArray) node;
                JsonArray target = nodeClazz == JsonArray.class
                        ? new JsonArray()
                        : (JsonArray) TypeRegistry.requireRegisteredPojoInfo(nodeClazz).requireCreatorInfo().forceNewPojo();
                Type elemType = Types.resolveTypeArgument(toType, List.class, 0);
                Class<?> elemBoxed = Types.rawBox(elemType);
                for (int i = 0; i < src.size(); i++) {
                    PathSegment cps = new PathSegment.Index(ps, i);
                    target.add(_deepCopy(src.getNode(i), elemType, elemBoxed, cps, config));
                }
                return target;
            }

            /*
             * Java array.
             */
            if (nodeClazz.isArray()) {
                int len = Array.getLength(node);
                Class<?> componentClass = nodeClazz.getComponentType();
                Object target = Array.newInstance(componentClass, len);
                if (componentClass.isPrimitive()) {
                    System.arraycopy(node, 0, target, 0, len);
                    return target;
                }
                Class<?> componentBoxed = Types.rawBox(componentClass);
                Type componentType = Types.arrayComponentType(toType, componentClass);
                for (int i = 0; i < len; i++) {
                    PathSegment cps = new PathSegment.Index(ps, i);
                    Array.set(target, i, _deepCopy(Array.get(node, i), componentType, componentBoxed, cps, config));
                }
                return target;
            }

            /*
             * Set.
             */
            if (node instanceof Set) {
                Set<Object> src = (Set<Object>) node;
                Set<Object> target = TypeRegistry.newSetContainer(nodeClazz, src.size(), true);
                Type elemType = Types.resolveTypeArgument(toType, Set.class, 0);
                Class<?> elemBoxed = Types.rawBox(elemType);
                int i = 0;
                for (Object value : src) {
                    PathSegment cps = new PathSegment.Index(ps, i++);
                    target.add(_deepCopy(value, elemType, elemBoxed, cps, config));
                }
                return target;
            }

            if (ti.externalNode != null) {
                return ti.externalNode.deepCopy(node);
            }

            /*
             * POJO / JOJO.
             */
            PojoInfo pojoInfo = ti.pojoInfo;
            if (pojoInfo != null) {
                /*
                 * If the declared target is a supertype (Object/interface/base
                 * class), the runtime POJO is what is actually being recreated.
                 *
                 * Its member types therefore need to be resolved against the
                 * runtime class rather than against the declared supertype.
                 */
                Type pojoType = nodeClazz == toBoxed ? toType : nodeClazz;
                return _deepCopyPojo(node, pojoType, nodeClazz, pojoInfo, ps, config);
            }

            NodeKind optionalKind = ti.optionalKind;
            if (optionalKind == NodeKind.OPTIONAL) {
                Object content = Optionals.unwrap(node, optionalKind);
                Type contentType = toBoxed == Optional.class ? Optionals.contentType(toType, optionalKind) : Object.class;
                return Optionals.wrap(_deepCopy(content, contentType, Types.rawBox(contentType), ps, config),
                        optionalKind);
            }
            if (optionalKind != null) return node;

            /*
             * Unknown immutable / unsupported value.
             */
            return node;
        } catch (BindingException e) {
            throw e;
        } catch (Exception e) {
            throw new BindingException("failed to deep copy node '" + Types.name(node) + "'", ps, e);
        }
    }

    private static Object _deepCopyPojo(Object source, Type type, Class<?> boxed, PojoInfo pojoInfo, PathSegment ps,
                                        NodeConfig config) {
        NodeKind.requireObnt(source);
        CreatorInfo ci = pojoInfo.requireCreatorInfo();
        int expected = pojoInfo.gettableProperties.length;
        if (source instanceof JsonObject) {
            expected += ((JsonObject) source).size();
        }
        TypeRegistry.PojoCreationSession session = new TypeRegistry.PojoCreationSession(ci, expected);

        /*
         * Static POJO properties.
         */
        for (PropertyInfo property : pojoInfo.gettableProperties) {
            String name = property.name;
            Object value = property.invokeGetter(source);
            NodeKind.requireObnt(value);
            PathSegment cps = new PathSegment.Name(ps, name);
            int argIdx = ci.getArgIndexOrAlias(name);
            if (argIdx >= 0) {
                Type argType = Types.resolveMemberType(type, boxed, ci.argTypes[argIdx]);
                Class<?> argBoxed = Types.rawBox(argType);
                ValueInfo valueInfo = ci.argValueCodecs[argIdx];
                Object copied = value != null && valueInfo != null
                        ? valueInfo.valueCopy(value)
                        : _deepCopy(value, argType, argBoxed, cps, config);
                session.acceptCtorArg(argIdx, copied);
                continue;
            }

            if (!property.settable) {
                continue;
            }

            Type propertyType = property.genericDependent
                    ? Types.resolveMemberType(type, boxed, property.type)
                    : property.type;
            Class<?> propertyBoxed = Types.rawBox(propertyType);
            Object copied = value != null && property.oneOfInfo == null && property.valueInfo != null
                    ? property.valueInfo.valueCopy(value)
                    : _deepCopy(value, propertyType, propertyBoxed, cps, config);
            session.acceptProperty(property, copied);
        }

        /*
         * JOJO dynamic members.
         *
         * JsonObject itself was handled before reaching this method, so a
         * JsonObject here necessarily represents a JOJO.
         */
        if (source instanceof JsonObject) {
            JsonObject jo = (JsonObject) source;
            for (Map.Entry<String, Object> entry : jo.entrySet()) {
                String key = entry.getKey();
                PathSegment cps = new PathSegment.Name(ps, key);
                session.acceptDynamic(key, _deepCopy(entry.getValue(), Object.class, Object.class, cps, config));
            }
        }

        return session.finish();
    }


    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object _convertString(String value, Class<?> toBoxed, PathSegment ps) {
        if (toBoxed == String.class) {
            return value;
        }
        if (toBoxed == Character.class) {
            return toChar(value, NodeConfig.DEFAULT);
        }
        if (toBoxed.isEnum()) {
            return Enum.valueOf((Class<? extends Enum>) toBoxed, value);
        }
        throw new BindingException(
                "cannot convert String '" + Strings.truncate(value) +
                        "' to '" + toBoxed.getName() + "'", ps);
    }


    // Map / JsonObject / external object -> target Object representation.
    // Accept native entry views directly; do not allocate source adapters.
    private static Object _convertFromObjectEntries(Iterable<Map.Entry<String, Object>> entries,
                                                   int sourceSize, boolean externalSource,
                                                   String sourceName,
                                                   Class<?> toBoxed,
                                                   Type type,
                                                   boolean deepCopy,
                                                   PathSegment ps,
                                                   NodeConfig config, String consumedDiscriminator) {
        if (Map.class.isAssignableFrom(toBoxed)) {
            Map<String, Object> map =
                    TypeRegistry.newMapContainer(toBoxed, sourceSize, false);

            Type valueType = Types.resolveTypeArgument(type, Map.class, 1);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            for (Map.Entry<String, Object> entry : entries) {
                PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                Object value = _convertSourceChild(entry.getValue(),
                        valueType, valueRaw, valueTi, deepCopy, cps, config, externalSource);
                map.put(entry.getKey(), value);
            }
            return map;
        }

        if (toBoxed == JsonObject.class) {
            JsonObject jo = new JsonObject();
            for (Map.Entry<String, Object> entry : entries) {
                PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                Object value = _convertSourceChild(entry.getValue(),
                        Object.class, Object.class, null, deepCopy, cps, config, externalSource);
                jo.put(entry.getKey(), value);
            }
            return jo;
        }

        PojoInfo pi = TypeRegistry.registerTypeInfo(toBoxed).pojoInfo;
        if (pi != null && !pi.isJajo) {
            return _convertPojoFromEntries(
                    entries, type, toBoxed, pi, deepCopy, ps, config, externalSource, consumedDiscriminator);
        }

        throw new BindingException(
                "cannot convert " + sourceName + " to '" + toBoxed.getName() + "'", ps);
    }

    /**
     * Maps entry-backed objects to POJO/JOJO targets. Source lookup differs from
     * the cached POJO source path, but Creator, property and dynamic writes share
     * exactly the same target conversion routines.
     */
    private static Object _convertPojoFromEntries(Iterable<Map.Entry<String, Object>> entries, Type type, Class<?> toBoxed,
                                                  PojoInfo pi, boolean deepCopy, PathSegment ps,
                                                  NodeConfig config, boolean externalSource, String consumedDiscriminator) {
        CreatorInfo ci = pi.requireCreatorInfo();
        Object direct = ci.hasNoArgsCreator() ? ci.newPojoNoArgs() : null;
        CreatorState state = direct == null ? new CreatorState(ci) : null;

        for (Map.Entry<String, Object> entry : entries) {
            String key = entry.getKey();
            Object rawValue = entry.getValue();
            int argIdx = ci.getArgIndexOrAlias(key);
            if (argIdx >= 0) {
                _acceptCreatorArgument(state, ci, argIdx, rawValue, type, toBoxed,
                        deepCopy, new PathSegment.Name(ps, key), config, externalSource);
                continue;
            }

            PropertyInfo propertyInfo = pi.getPropertyNoAlias(key);
            if (propertyInfo != null) {
                if (propertyInfo.settable) {
                    _acceptPojoProperty(direct, state, propertyInfo, rawValue, type, toBoxed,
                            deepCopy, new PathSegment.Name(ps, key), config, externalSource);
                }
                continue;
            }

            if (pi.isJojo && pi.readDynamic) {
                Object value = _convertSourceChild(rawValue, Object.class, Object.class, null,
                        deepCopy, new PathSegment.Name(ps, key), config, externalSource);
                if (direct != null) {
                    ((JsonObject) direct).put(key, value);
                } else {
                    state.acceptDynamic(key, value);
                }
            } else if (!config.allowUnknownProperties && !key.equals(consumedDiscriminator)) {
                throw new BindingException("unknown property '" + key + "'", new PathSegment.Name(ps, key));
            }
        }

        return direct != null ? direct : state.finish();
    }

    /**
     * Shared Creator argument conversion for entry-backed and cached POJO
     * sources. The original source field name supplies the error path.
     */
    private static void _acceptCreatorArgument(CreatorState state, CreatorInfo creator,
                                               int argIdx, Object rawValue,
                                               Type targetType, Class<?> targetClass,
                                               boolean deepCopy, PathSegment ps,
                                               NodeConfig config, boolean externalSource) {
        NodeKind.requireObnt(rawValue);
        if (!config.allowNullProperties && (rawValue == null || JsonType.of(rawValue) == JsonType.NULL))
            throw new BindingException("null property", ps);
        Type argType = Types.resolveMemberType(targetType, targetClass, creator.argTypes[argIdx]);
        Class<?> argRaw = Types.rawBox(argType);
        TypeInfo ti = TypeRegistry.registerTypeInfo(argRaw);
        ValueInfo codec = creator.argValueCodecs[argIdx];
        // Only a codec explicitly selected on the creator parameter is strict.
        // Unannotated value parameters must select by the incoming JSON shape.
        OneOfInfo explicitOneOf = creator.argOneOfInfos[argIdx];
        Object value = explicitOneOf != null
                ? (rawValue == null ? null : _convertOneOf(rawValue, argRaw, explicitOneOf, deepCopy, ps, config))
                : ti.oneOfInfo == null && codec != null
                ? _convertValue(rawValue, argRaw, codec, deepCopy, ps, config)
                : _convertSourceChild(rawValue, argType, argRaw, ti,
                        deepCopy, ps, config, externalSource);
        state.acceptCtorArg(argIdx, value);
    }

    /** Shared field conversion for direct construction and delayed Creators. */
    private static void _acceptPojoProperty(Object direct, CreatorState state, PropertyInfo property,
                                            Object rawValue, Type targetType, Class<?> targetClass,
                                            boolean deepCopy, PathSegment ps,
                                            NodeConfig config, boolean externalSource) {
        NodeKind.requireObnt(direct);
        NodeKind.requireObnt(rawValue);
        if (!config.allowNullProperties && (rawValue == null || JsonType.of(rawValue) == JsonType.NULL))
            throw new BindingException("null property", ps);
        Type fieldType = property.genericDependent
                ? Types.resolveMemberType(targetType, targetClass, property.type)
                : property.type;
        Class<?> fieldRaw = property.genericDependent
                ? Types.rawBox(fieldType)
                : property.boxed;

        Object value;
        if (property.oneOfInfo != null) {
            value = rawValue == null ? null
                    : _convertOneOf(rawValue, fieldRaw, property.oneOfInfo, deepCopy, ps, config);
        } else if (property.valueInfo != null) {
            value = _convertValue(rawValue, fieldRaw, property.valueInfo, deepCopy, ps, config);
        } else {
            // Generic-dependent fields require the resolved owner type, not the declaration hint.
            TypeInfo declaredInfo = property.genericDependent || property.typeInfo == null
                    ? null : property.typeInfo.get();
            value = _convertSourceChild(rawValue, fieldType, fieldRaw, declaredInfo,
                    deepCopy, ps, config, externalSource);
        }

        if (direct != null) {
            property.invokeSetter(direct, value);
        } else if (state.isCreated()) {
            property.invokeSetter(state.pojo(), value);
        } else {
            state.bufferProperty(property, value);
        }
    }

    // Set -> List/JsonArray/JAJO/Array/Set
    private static Object _convertFromSet(Set<Object> oldSet,
                                          Class<?> toBoxed,
                                          Type type,
                                          boolean deepCopy,
                                          PathSegment ps,
                                          NodeConfig config) {
        int size = oldSet.size();

        if (List.class.isAssignableFrom(toBoxed)) {
            Type valueType = Types.resolveTypeArgument(type, List.class, 0);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            List<Object> list =
                    TypeRegistry.newListContainer(toBoxed, size, false);

            int i = 0;
            for (Object value : oldSet) {
                list.add(_convert(value, valueType, valueRaw, valueTi,
                        deepCopy, new PathSegment.Index(ps, i++), config));
            }
            return list;
        }

        if (toBoxed == JsonArray.class) {
            JsonArray ja = new JsonArray();
            int i = 0;
            for (Object value : oldSet) {
                ja.add(_convert(value,
                        Object.class, Object.class, null, deepCopy,
                        new PathSegment.Index(ps, i++), config));
            }
            return ja;
        }

        if (JsonArray.class.isAssignableFrom(toBoxed)) {
            PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(toBoxed);
            JsonArray jajo = (JsonArray) pi.requireCreatorInfo().forceNewPojo();
            Class<?> valueRaw = jajo.elementClass();
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            int i = 0;
            for (Object value : oldSet) {
                jajo.add(_convert(value,
                        valueRaw, valueRaw, valueTi, deepCopy,
                        new PathSegment.Index(ps, i++), config));
            }
            return jajo;
        }

        if (toBoxed.isArray()) {
            Class<?> componentClass = toBoxed.getComponentType();
            Type valueType = Types.arrayComponentType(type, componentClass);
            Class<?> valueRaw = Types.rawBox(componentClass);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            Object array = Array.newInstance(componentClass, size);
            int i = 0;
            for (Object value : oldSet) {
                Array.set(array, i, _convert(value,
                        valueType, valueRaw, valueTi, deepCopy,
                        new PathSegment.Index(ps, i++), config));
            }
            return array;
        }

        if (Set.class.isAssignableFrom(toBoxed)) {
            Type valueType = Types.resolveTypeArgument(type, Set.class, 0);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            Set<Object> set =
                    TypeRegistry.newSetContainer(toBoxed, size, false);

            int i = 0;
            for (Object value : oldSet) {
                set.add(_convert(value, valueType, valueRaw, valueTi,
                        deepCopy, new PathSegment.Index(ps, i++), config));
            }
            return set;
        }

        throw new BindingException(
                "cannot convert Set to '" + toBoxed.getName() + "'", ps);
    }

    private static Object _convertFromIndexedSource(Object source, ExternalNode<Object, Object> external,
                                                    String sourceName,
                                                    Class<?> toBoxed,
                                                    Type type,
                                                    boolean deepCopy,
                                                    PathSegment ps,
                                                    NodeConfig config) {
        NodeKind.requireObnt(source);
        // Snapshot only sequential Lists; indexed reads on them can be quadratic.
        // Keep native external, JsonArray (getNode), array and RandomAccess reads unchanged.
        if (source instanceof List && !(source instanceof RandomAccess)) {
            source = ((List<?>) source).toArray();
        }
        int size = _indexedSize(source, external);
        boolean externalSource = external != null;
        if (List.class.isAssignableFrom(toBoxed)) {
            Type valueType = Types.resolveTypeArgument(type, List.class, 0);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            List<Object> list =
                    TypeRegistry.newListContainer(toBoxed, size, false);

            for (int i = 0; i < size; i++) {
                PathSegment cps = new PathSegment.Index(ps, i);
                list.add(_convertSourceChild(_indexedValue(source, external, i),
                        valueType, valueRaw, valueTi, deepCopy, cps, config, externalSource));
            }
            return list;
        }

        if (toBoxed == JsonArray.class) {
            JsonArray ja = new JsonArray();
            for (int i = 0; i < size; i++) {
                PathSegment cps = new PathSegment.Index(ps, i);
                ja.add(_convertSourceChild(_indexedValue(source, external, i),
                        Object.class, Object.class, null, deepCopy, cps, config, externalSource));
            }
            return ja;
        }

        if (JsonArray.class.isAssignableFrom(toBoxed)) {
            PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(toBoxed);
            JsonArray jajo = (JsonArray) pi.requireCreatorInfo().forceNewPojo();
            Class<?> valueRaw = jajo.elementClass();
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            for (int i = 0; i < size; i++) {
                PathSegment cps = new PathSegment.Index(ps, i);
                jajo.add(_convertSourceChild(_indexedValue(source, external, i),
                        valueRaw, valueRaw, valueTi, deepCopy, cps, config, externalSource));
            }
            return jajo;
        }

        if (toBoxed.isArray()) {
            Class<?> componentClass = toBoxed.getComponentType();
            Type valueType = Types.arrayComponentType(type, componentClass);
            Class<?> valueRaw = Types.rawBox(componentClass);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            Object array = Array.newInstance(componentClass, size);
            for (int i = 0; i < size; i++) {
                PathSegment cps = new PathSegment.Index(ps, i);
                Array.set(array, i, _convertSourceChild(_indexedValue(source, external, i),
                        valueType, valueRaw, valueTi, deepCopy, cps, config, externalSource));
            }
            return array;
        }

        if (Set.class.isAssignableFrom(toBoxed)) {
            Type valueType = Types.resolveTypeArgument(type, Set.class, 0);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);

            Set<Object> set =
                    TypeRegistry.newSetContainer(toBoxed, size, false);

            for (int i = 0; i < size; i++) {
                PathSegment cps = new PathSegment.Index(ps, i);
                set.add(_convertSourceChild(_indexedValue(source, external, i),
                        valueType, valueRaw, valueTi, deepCopy, cps, config, externalSource));
            }
            return set;
        }

        throw new BindingException(
                "cannot convert " + sourceName + " to '" +
                        toBoxed.getName() + "'", ps);
    }


    private static int _indexedSize(Object source, ExternalNode<Object, Object> external) {
        NodeKind.requireObnt(source);
        if (external != null) return external.sizeInArray(source);
        if (source instanceof List) return ((List<?>) source).size();
        if (source instanceof JsonArray) return ((JsonArray) source).size();
        return Array.getLength(source);
    }

    private static Object _indexedValue(Object source, ExternalNode<Object, Object> external, int index) {
        NodeKind.requireObnt(source);
        if (external != null) return external.getInArray(source, index);
        if (source instanceof List) return ((List<?>) source).get(index);
        if (source instanceof JsonArray) return ((JsonArray) source).getNode(index);
        if (source instanceof Object[]) return ((Object[]) source)[index];
        if (source instanceof int[]) return ((int[]) source)[index];
        if (source instanceof long[]) return ((long[]) source)[index];
        if (source instanceof byte[]) return ((byte[]) source)[index];
        if (source instanceof short[]) return ((short[]) source)[index];
        if (source instanceof float[]) return ((float[]) source)[index];
        if (source instanceof double[]) return ((double[]) source)[index];
        if (source instanceof boolean[]) return ((boolean[]) source)[index];
        if (source instanceof char[]) return ((char[]) source)[index];
        throw new AssertionError("Unsupported indexed source: " + source.getClass());
    }

    // POJO -> Map/JsonObject/JOJO/POJO
    private static Object _convertFromPojo(Object node,
                                           PojoInfo sourceInfo,
                                           Class<?> toBoxed,
                                           Type type,
                                           boolean deepCopy,
                                           PathSegment ps,
                                           NodeConfig config, String consumedDiscriminator) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        if (Map.class.isAssignableFrom(toBoxed)) {
            Map<String, Object> map = TypeRegistry.newMapContainer(
                    toBoxed, sourceInfo.gettableProperties.length, false);

            Type valueType = Types.resolveTypeArgument(type, Map.class, 1);
            Class<?> valueRaw = Types.rawBox(valueType);
            TypeInfo valueTi = TypeRegistry.registerTypeInfo(valueRaw);
            for (PropertyInfo propertyInfo : sourceInfo.gettableProperties) {
                Object value = propertyInfo.invokeGetter(node);
                PathSegment cps = new PathSegment.Name(ps, propertyInfo.name);
                map.put(propertyInfo.name,
                        _convert(value, valueType, valueRaw, valueTi, deepCopy, cps, config));
            }
            return map;
        }

        if (toBoxed == JsonObject.class) {
            JsonObject jo = new JsonObject();
            for (PropertyInfo propertyInfo : sourceInfo.gettableProperties) {
                Object value = propertyInfo.invokeGetter(node);
                PathSegment cps = new PathSegment.Name(ps, propertyInfo.name);
                jo.put(propertyInfo.name,
                        _convert(value, Object.class, Object.class, null, deepCopy, cps, config));
            }
            return jo;
        }

        PojoInfo targetInfo = TypeRegistry.registerTypeInfo(toBoxed).pojoInfo;
        if (targetInfo != null && !targetInfo.isJajo) {
            return _convertPojoFromProperties(node, sourceInfo, type, toBoxed, targetInfo, deepCopy, ps, config,
                    consumedDiscriminator);
        }

        throw new BindingException("cannot convert POJO to '" + toBoxed.getName() + "'", ps);
    }

    private static Object _convertPojoFromProperties(Object source,
                                                     PojoInfo sourceInfo,
                                                     Type type,
                                                     Class<?> toBoxed,
                                                     PojoInfo targetInfo,
                                                     boolean deepCopy,
                                                     PathSegment ps,
                                                     NodeConfig config, String consumedDiscriminator) {
        NodeKind.requireObnt(source);
        CreatorInfo ci = targetInfo.requireCreatorInfo();
        Object direct = ci.hasNoArgsCreator() ? ci.newPojoNoArgs() : null;
        CreatorState state = direct == null ? new CreatorState(ci) : null;
        boolean includeDynamic = targetInfo.isJojo && targetInfo.readDynamic;

        for (PropertyInfo sourceProperty : sourceInfo.gettableProperties) {
            String name = sourceProperty.name;
            int argIdx = ci.getArgIndexOrAlias(name);
            PropertyInfo targetProperty = argIdx < 0 ? targetInfo.getPropertyNoAlias(name) : null;
            if (argIdx < 0 && !(targetProperty != null ? targetProperty.settable : includeDynamic)) {
                if (targetProperty == null && !config.allowUnknownProperties && !name.equals(consumedDiscriminator))
                    throw new BindingException("unknown property '" + name + "'", new PathSegment.Name(ps, name));
                continue;
            }

            Object rawValue = sourceProperty.invokeGetter(source);
            PathSegment cps = new PathSegment.Name(ps, name);
            if (argIdx >= 0) {
                _acceptCreatorArgument(state, ci, argIdx, rawValue, type, toBoxed,
                        deepCopy, cps, config, false);
                continue;
            }

            if (targetProperty != null) {
                _acceptPojoProperty(direct, state, targetProperty, rawValue, type, toBoxed,
                        deepCopy, cps, config, false);
                continue;
            }

            Object value = _convert(rawValue, Object.class, Object.class, null, deepCopy, cps, config);
            if (direct != null) {
                ((JsonObject) direct).put(name, value);
            } else {
                state.acceptDynamic(name, value);
            }
        }

        return direct != null ? direct : state.finish();
    }


    private static Object _convertSourceChild(Object value, Type type, Class<?> raw,
                                               TypeInfo ti, boolean deepCopy,
                                               PathSegment ps, NodeConfig config,
                                               boolean externalSource) {
        NodeKind.requireObnt(value);
        if (externalSource && raw == Object.class) {
            return _convertToRaw(value, ps, config);
        }
        return _convert(value, type, raw, ti, deepCopy, ps, config);
    }


    /*
     * --------------------------------------------------------------
     * Raw conversion
     * --------------------------------------------------------------
     */

    @SuppressWarnings("unchecked")
    private static Object _convertToRaw(Object node, PathSegment ps, NodeConfig config) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(node);
        try {
            if (node == null) return null;

            if (node instanceof String) {
                return node.toString();
            }

            if (node instanceof Number) {
                return node;
            }

            if (node instanceof Boolean) {
                return node;
            }

            if (node instanceof Map) {
                Map<String, Object> oldMap = (Map<String, Object>) node;
                Map<String, Object> newMap = TypeRegistry.newMapContainer(LinkedHashMap.class, oldMap.size(), false);

                for (Map.Entry<String, Object> entry : oldMap.entrySet()) {
                    PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                    newMap.put(entry.getKey(), _convertToRaw(entry.getValue(), cps, config));
                }
                return newMap;
            }

            if (node instanceof List) {
                List<Object> oldList = (List<Object>) node;
                List<Object> newList = new ArrayList<>(oldList.size());

                int i = 0;
                for (Object value : oldList) {
                    PathSegment cps = new PathSegment.Index(ps, i++);
                    newList.add(_convertToRaw(value, cps, config));
                }
                return newList;
            }

            Class<?> rawClazz = node.getClass();

            if (node instanceof JsonObject) {
                JsonObject jo = (JsonObject) node;

                if (rawClazz == JsonObject.class) {
                    Map<String, Object> newMap = TypeRegistry.newMapContainer(LinkedHashMap.class, jo.size(), false);

                    for (Map.Entry<String, Object> entry : jo.entrySet()) {
                        PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                        newMap.put(entry.getKey(), _convertToRaw(entry.getValue(), cps, config));
                    }
                    return newMap;
                }

                PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(rawClazz);
                Map<String, Object> dynamic = pi.writeDynamic ? InternalAccess.dynamicMembers(jo) : null;

                int size = pi.gettableProperties.length + (dynamic == null ? 0 : dynamic.size());

                Map<String, Object> newMap = TypeRegistry.newMapContainer(LinkedHashMap.class, size, false);

                for (PropertyInfo propertyInfo : pi.gettableProperties) {
                    Object value = propertyInfo.invokeGetter(node);
                    PathSegment cps = new PathSegment.Name(ps, propertyInfo.name);

                    Object raw = value != null && propertyInfo.valueInfo != null
                            ? propertyInfo.valueInfo.valueToRaw(value)
                            : _convertToRaw(value, cps, config);

                    newMap.put(propertyInfo.name, raw);
                }

                if (dynamic != null) {
                    for (Map.Entry<String, Object> entry : dynamic.entrySet()) {
                        PathSegment cps = new PathSegment.Name(ps, entry.getKey());
                        newMap.put(entry.getKey(), _convertToRaw(entry.getValue(), cps, config));
                    }
                }

                return newMap;
            }

            if (node instanceof JsonArray) {
                JsonArray ja = (JsonArray) node;
                List<Object> newList = new ArrayList<>(ja.size());

                for (int i = 0, len = ja.size(); i < len; i++) {
                    PathSegment cps = new PathSegment.Index(ps, i);
                    newList.add(_convertToRaw(ja.getNode(i), cps, config));
                }
                return newList;
            }

            if (rawClazz.isArray()) {
                int len = Array.getLength(node);
                List<Object> newList = new ArrayList<>(len);

                for (int i = 0; i < len; i++) {
                    PathSegment cps = new PathSegment.Index(ps, i);
                    newList.add(_convertToRaw(Array.get(node, i), cps, config));
                }
                return newList;
            }

            if (node instanceof Set) {
                Set<Object> set = (Set<Object>) node;
                List<Object> newList = new ArrayList<>(set.size());

                int i = 0;
                for (Object value : set) {
                    PathSegment cps = new PathSegment.Index(ps, i++);
                    newList.add(_convertToRaw(value, cps, config));
                }
                return newList;
            }

            if (node instanceof Character) {
                return node.toString();
            }

            if (node instanceof Enum) {
                return ((Enum<?>) node).name();
            }

            TypeInfo ti = TypeRegistry.registerTypeInfo(rawClazz);
            if (ti.externalNode != null) {
                ExternalNode<Object, Object> external = ti.externalNode;
                switch (external.jsonType(node)) {
                    case NULL:
                        return null;
                    case STRING:
                        return external.toString(node);
                    case NUMBER:
                        return external.toNumber(node);
                    case BOOLEAN:
                        return external.toBoolean(node);
                    case OBJECT: {
                        Map<String, Object> map = new LinkedHashMap<>();
                        for (Map.Entry<String, Object> entry : external.entrySetInObject(node)) {
                            map.put(entry.getKey(), _convertToRaw(entry.getValue(),
                                    new PathSegment.Name(ps, entry.getKey()), config));
                        }
                        return map;
                    }
                    case ARRAY: {
                        int size = external.sizeInArray(node);
                        List<Object> list = new ArrayList<>(size);
                        for (int i = 0; i < size; i++) {
                            list.add(_convertToRaw(external.getInArray(node, i),
                                    new PathSegment.Index(ps, i), config));
                        }
                        return list;
                    }
                    default:
                        throw new BindingException("unsupported external node type '" + Types.name(node) + "'", ps);
                }
            }
            if (ti.valueSet != null) {
                String valueFormat = config.valueFormat(rawClazz);
                ValueInfo valueInfo = ti.requireValueInfo(valueFormat);
                return valueInfo.valueToRaw(node);
            }

            PojoInfo pi = ti.pojoInfo;
            if (pi != null) {
                Map<String, Object> newMap = TypeRegistry.newMapContainer(LinkedHashMap.class,
                        pi.gettableProperties.length, false);

                for (PropertyInfo propertyInfo : pi.gettableProperties) {
                    Object value = propertyInfo.invokeGetter(node);
                    PathSegment cps = new PathSegment.Name(ps, propertyInfo.name);

                    Object raw = value != null && propertyInfo.valueInfo != null
                            ? propertyInfo.valueInfo.valueToRaw(value)
                            : _convertToRaw(value, cps, config);

                    newMap.put(propertyInfo.name, raw);
                }

                return newMap;
            }

            if (ti.optionalKind != null) {
                return _convertToRaw(Optionals.unwrap(node, ti.optionalKind), ps, config);
            }

            throw new BindingException("unsupported node type '" + Types.name(node) + "'", ps);
        } catch (BindingException e) {
            throw e;
        } catch (Exception e) {
            throw new BindingException("cannot convert node from '" + Types.name(node) +
                    "' to raw (Map/List/String/Number/Boolean/null)", ps, e);
        }
    }

}
