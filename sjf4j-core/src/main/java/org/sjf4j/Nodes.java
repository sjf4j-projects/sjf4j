package org.sjf4j;

import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;


/**
 * Core utilities for SJF4J's OBNT (Object-Based Node Tree).
 * <p>
 * {@code Nodes} is the default-configuration facade for working directly with OBNT values:
 * Java object graphs composed of object nodes, array nodes, and value nodes.
 *
 * <p>It provides type conversion, inspection, traversal, equality, hashing,
 * copying, and container access for {@link JsonObject}, {@link JsonArray}, and
 * plain {@link Map}/{@link List} values. Backend-native or external tree
 * representations are supported only by individual operations where documented.
 * <p>
 * Conversion methods prefixed with {@code to} use strict scalar semantics;
 * methods prefixed with {@code as} allow scalar coercion where supported.
 * Both return {@code null} for a null input, but incompatible non-null values
 * can still throw rather than silently becoming {@code null}.
 */
public final class Nodes {

    private Nodes() {}

    /*
     * --------------------------------------------------------------
     * Direct Conversion (to / as)
     * --------------------------------------------------------------
     */

    /**
     * Converts a node to a String with strict type checking.
     */
    public static String toString(Object node) {
        return NodeMapper.toString(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a String with flexible type conversion.
     */
    public static String asString(Object node) {
        return NodeMapper.asString(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Character using strict conversion.
     */
    public static Character toChar(Object node) {
        return NodeMapper.toChar(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Character using lenient conversion.
     */
    public static Character asChar(Object node) {
        return NodeMapper.asChar(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to enum using strict conversion.
     */
    public static <E extends Enum<E>> E toEnum(Object node, Class<E> enumClazz) {
        return NodeMapper.toEnum(node, enumClazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to enum using lenient conversion.
     */
    public static <E extends Enum<E>> E asEnum(Object node, Class<E> enumClazz) {
        return NodeMapper.asEnum(node, enumClazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a Number with strict type checking.
     */
    public static Number toNumber(Object node) {
        return NodeMapper.toNumber(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a Number with flexible type conversion.
     */
    public static Number asNumber(Object node) {
        return NodeMapper.asNumber(node, NodeConfig.DEFAULT);
    }


    /**
     * Converts a node to a Long with strict type checking.
     */
    public static Long toLong(Object node) {
        return NodeMapper.toLong(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a Long with flexible type conversion.
     */
    public static Long asLong(Object node) {
        return NodeMapper.asLong(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to an Integer with strict type checking.
     */
    public static Integer toInt(Object node) {
        return NodeMapper.toInt(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to an Integer with flexible type conversion.
     */
    public static Integer asInt(Object node) {
        return NodeMapper.asInt(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a Short with strict type checking.
     */
    public static Short toShort(Object node) {
        return NodeMapper.toShort(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to a Short with flexible type conversion.
     */
    public static Short asShort(Object node) {
        return NodeMapper.asShort(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Byte using strict conversion.
     */
    public static Byte toByte(Object node) {
        return NodeMapper.toByte(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Byte using lenient conversion.
     */
    public static Byte asByte(Object node) {
        return NodeMapper.asByte(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Double using strict conversion.
     */
    public static Double toDouble(Object node) {
        return NodeMapper.toDouble(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Double using lenient conversion.
     */
    public static Double asDouble(Object node) {
        return NodeMapper.asDouble(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Float using strict conversion.
     */
    public static Float toFloat(Object node) {
        return NodeMapper.toFloat(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Float using lenient conversion.
     */
    public static Float asFloat(Object node) {
        return NodeMapper.asFloat(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to BigInteger using strict conversion.
     */
    public static BigInteger toBigInteger(Object node) {
        return NodeMapper.toBigInteger(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to BigInteger using lenient conversion.
     */
    public static BigInteger asBigInteger(Object node) {
        return NodeMapper.asBigInteger(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to BigDecimal using strict conversion.
     */
    public static BigDecimal toBigDecimal(Object node) {
        return NodeMapper.toBigDecimal(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to BigDecimal using lenient conversion.
     */
    public static BigDecimal asBigDecimal(Object node) {
        return NodeMapper.asBigDecimal(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Boolean using strict conversion.
     */
    public static Boolean toBoolean(Object node) {
        return NodeMapper.toBoolean(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Boolean using lenient conversion.
     */
    public static Boolean asBoolean(Object node) {
        return NodeMapper.asBoolean(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts an OBNT value to an object node represented by {@link JsonObject}.
     * <p>
     * Existing {@link JsonObject} instances are returned as-is. {@link Map}
     * inputs are copied into a new outer container. Other object node
     * representations are materialized from their gettable members. Nested
     * values retain their original references; this is not a deep copy.
     */
    public static JsonObject toJsonObject(Object node) {
        return NodeMapper.toJsonObject(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts an OBNT value to a map with {@link Object} values.
     * <p>
     * Existing {@link Map} instances are returned as-is. {@link JsonObject}
     * and other object node representations are projected into a new outer map by
     * gettable members; entry values are not recursively converted.
     */
    public static Map<String, Object> toMap(Object node) {
        return NodeMapper.toMap(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts object members to the requested value type. Unlike
     * {@link #toMap(Object)}, this may convert entry values.
     */
    public static <T> Map<String, T> toMap(Object node, Class<T> valueClazz) {
        return NodeMapper.toMap(node, valueClazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts an OBNT value to an array node represented by {@link JsonArray}.
     * <p>
     * Existing {@link JsonArray} instances are returned as-is. {@link List}
     * inputs are copied into a new outer container. Other array node
     * representations are materialized from their elements. Nested
     * values retain their original references; this is not a deep copy.
     */
    public static JsonArray toJsonArray(Object node) {
        return NodeMapper.toJsonArray(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts an OBNT value to a list with {@link Object} values.
     * <p>
     * Existing {@link List} instances are returned as-is. {@link JsonArray}
     * follows {@link JsonArray#toList()} snapshot semantics; other array node
     * representations are materialized into a new outer list. Elements are not
     * recursively converted.
     */
    public static List<Object> toList(Object node) {
        return NodeMapper.toList(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts array elements to the requested element type. Unlike
     * {@link #toList(Object)}, this may convert elements.
     */
    public static <T> List<T> toList(Object node, Class<T> elementClazz) {
        return NodeMapper.toList(node, elementClazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Object array.
     */
    public static Object[] toArray(Object node) {
        return NodeMapper.toArray(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to typed array.
     */
    public static <T> T[] toArray(Object node, Class<T> componentClazz) {
        return NodeMapper.toArray(node, componentClazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to Set with Object values.
     */
    public static Set<Object> toSet(Object node) {
        return NodeMapper.toSet(node, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to typed Set.
     */
    public static <T> Set<T> toSet(Object node, Class<T> elementClazz) {
        return NodeMapper.toSet(node, elementClazz, NodeConfig.DEFAULT);
    }

    /**
     * Adapts a node to the requested class using strict scalar conversion.
     * Compatible values may be returned without copying. Map to JsonObject and
     * List to JsonArray copy only the outer container, retaining nested values.
     */
    public static <T> T to(Object node, Class<T> clazz) {
        return NodeMapper.to(node, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Converts a node to target type using lenient conversion.
     * <p>
     * Lenient mode allows cross-type scalar coercion when possible (for example
     * string to number/boolean). It does not make nested structural mapping
     * lenient; an invalid enum may return {@code null}, while other invalid
     * conversions can throw.
     */
    public static <T> T as(Object node, Class<T> clazz) {
        return NodeMapper.as(node, clazz, NodeConfig.DEFAULT);
    }


    /*
     * --------------------------------------------------------------
     * Basic
     * --------------------------------------------------------------
     */


    /**
     * Compares two values using OBNT semantics instead of Java type identity.
     * <p>
     * Object nodes are compared by gettable key/value pairs, array nodes are
     * compared by order and element values, and number value nodes are
     * compared by numeric value (not boxed type).
     */
    public static boolean equals(Object source, Object target) {
        return NodeWalker.equals(source, target, NodeConfig.DEFAULT);
    }

    /**
     * Computes a hash code aligned with {@link #equals(Object, Object)}
     * OBNT semantics.
     * <p>
     * Object nodes are hashed from gettable key/value pairs (order-insensitive
     * for object members), while array nodes are hashed in iteration order.
     */
    public static int hash(Object node) {
        return NodeWalker.hash(node, NodeConfig.DEFAULT);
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
    public static <T> T copy(T node) {
        return NodeMapper.copy(node);
    }

    /**
     * Returns a compact, human-readable representation of the given object.
     * <p>
     * This method is mainly used for debugging and logging. It prints objects
     * in a deterministic, structure-oriented format instead of relying on
     * {@link Object#toString()}.
     *
     * <h3>Type Notation</h3>
     * <ul>
     *   <li>{@code {..}}       - Map</li>
     *   <li>{@code J{..}}      - JsonObject</li>
     *   <li>{@code @Type{..}}  - POJO / JOJO / External Object</li>
     *   <li>{@code [..]}       - List</li>
     *   <li>{@code J[..]}      - JsonArray</li>
     *   <li>{@code A[..]}      - Array</li>
     *   <li>{@code S[..]}      - Set</li>
     *   <li>{@code @Type[..]}  - JAJO / External Array</li>
     *   <li>{@code @Type#raw}  - NodeValue / External value</li>
     *   <li>{@code @Optional(value)} - native Optional wrapper and its content</li>
     *   <li>{@code !node}      - Unknown</li>
     * </ul>
     *
     * <h3>Example</h3>
     * <pre>{@code
     * J{email=.com, user=@User{*id=1, name={a=b, c=d}}, arr=A[haha, xi, 1], date=@LocalDate#2025-12-29}
     * }</pre>
     *
     * @param node the object to inspect
     * @return a compact structural string
     */
    public static String inspect(Object node) {
        return NodeWalker.inspect(node, NodeConfig.DEFAULT);
    }

    /**
     * Returns a compact structural shape string of the given object.
     * <p>
     * The output is similar to {@link #inspect(Object)}, but does not print the
     * actual value content.
     *
     * <h3>Examples</h3>
     * <pre>{@code
     * Nodes.shape(JsonObject.of("name", "han", "age", 18))
     * // => J{name=String, age=Integer}
     *
     * Nodes.shape(JsonArray.of("a", "b"))
     * // => J[String, String]
     * }</pre>
     *
     * @param node the object to inspect structurally
     * @return a compact structural shape string
     */
    public static String shape(Object node) {
        return NodeWalker.shape(node, NodeConfig.DEFAULT);
    }



    /*
     * --------------------------------------------------------------
     * Visit
     * --------------------------------------------------------------
     */

    /**
     * Visits each gettable member in an object node.
     */
    public static void forEachObject(Object node, BiConsumer<String, Object> consumer) {
        NodeWalker.forEachObject(node, consumer);
    }


    /**
     * Returns true if any gettable object member matches the predicate.
     */
    public static boolean anyMatchInObject(Object node, BiPredicate<String, Object> predicate) {
        return NodeWalker.anyMatchInObject(node, predicate);
    }


    /**
     * Replaces object-entry values in place using the given mapper.
     * <p>
     * The mapper receives each gettable-and-settable entry key and current value,
     * and returns the new value to store. Returns true when at least one entry
     * changes by reference.
     */
    public static boolean replaceAllInObject(Object node, BiFunction<String, Object, Object> replacer) {
        return NodeWalker.replaceAllInObject(node, replacer);
    }

    /**
     * Removes object members that match the predicate.
     * <p>
     * This operation applies to removable object members only. Declared POJO
     * properties are not considered removable members and therefore are left
     * unchanged. For supported backend-native object tree representations,
     * matching keys are collected first and removed afterward so live key views
     * remain safe to traverse.
     */
    public static boolean removeIfInObject(Object node, BiPredicate<String, Object> predicate) {
        return NodeWalker.removeIfInObject(node, predicate);
    }


    /**
     * Visits each element in an array node.
     */
    public static void forEachArray(Object node, IdxConsumer<Object> consumer) {
        NodeWalker.forEachArray(node, consumer);
    }

    /**
     * Returns true if any element matches the predicate.
     */
    public static boolean anyMatchInArray(Object node, IdxPredicate<Object> predicate) {
        return NodeWalker.anyMatchInArray(node, predicate);
    }

    /**
     * Returns the number of gettable members in an object node.
     */
    public static int sizeInObject(Object node) {
        return NodeWalker.sizeInObject(node);
    }

    /**
     * Returns the number of elements in an array node.
     */
    public static int sizeInArray(Object node) {
        return NodeWalker.sizeInArray(node);
    }

    /**
     * Returns true if an array has two elements equal under OBNT JSON semantics.
     * Uses {@link #hash(Object)} and {@link #equals(Object, Object)} so
     * equivalent numeric values and mixed node representations compare correctly.
     */
    public static boolean hasDuplicateInArray(Object node) {
        return NodeWalker.hasDuplicateInArray(node, NodeConfig.DEFAULT);
    }

    /**
     * Returns the gettable key set for an object node.
     * <p>
     * Map and {@link JsonObject} inputs return their live key views. POJO inputs
     * return the structural gettable-property key view; callers must treat it as
     * read-only metadata.
     */
    public static Set<String> keySetInObject(Object node) {
        return NodeWalker.keySetInObject(node);
    }

    /**
     * Returns the gettable entry set for an object node.
     * <p>
     * Map and {@link JsonObject} inputs return live entry views. POJO inputs
     * return a read-only projection of gettable properties; modifying returned
     * entries does not write back to the POJO.
     */
    public static Set<Map.Entry<String, Object>> entrySetInObject(Object node) {
        return NodeWalker.entrySetInObject(node);
    }

    /**
     * Returns an iterator over an array node.
     */
    public static Iterator<Object> iteratorInArray(Object node) {
        return NodeWalker.iteratorInArray(node);
    }

    /**
     * Returns true when an object node contains a gettable key.
     */
    public static boolean containsInObject(Object node, String key) {
        return NodeWalker.containsInObject(node, key);
    }

    /**
     * Returns whether an index is valid for an indexed array node.
     * Negative indexes are normalized against current size.
     * Java Set does not support indexed access.
     */
    public static boolean containsInArray(Object node, int idx) {
        return NodeWalker.containsInArray(node, idx);
    }

    /**
     * Gets a value by key from an object node.
     * <p>
     * Only gettable members participate in this view. For POJO representations, properties
     * without a getter behave as absent and return {@code null}.
     */
    public static Object getInObject(Object node, String key) {
        return NodeWalker.getInObject(node, key);
    }

    /**
     * Gets a value by key from an object node and converts it to the
     * requested target type.
     */
    public static <T> T getInObject(Object node, String key, Class<T> clazz) {
        return NodeWalker.getInObject(node, key, clazz);
    }

    /**
     * Gets a value by index from an array node.
     * <p>
     * Negative indexes are supported ({@code -1} means last element). For List
     * and Java arrays, out-of-range access returns {@code null}. Java Set rejects
     * indexed access. JsonArray behavior
     * follows {@link JsonArray#getNode(int)}.
     */
    public static Object getInArray(Object node, int idx) {
        return NodeWalker.getInArray(node, idx);
    }

    /**
     * Gets a value by index from an array node and converts it to the
     * requested target type.
     */
    public static <T> T getInArray(Object node, int idx, Class<T> clazz) {
        return NodeWalker.getInArray(node, idx, clazz);
    }

    /**
     * Creates a missing object node of the declared type, including Optional wrappers.
     */
    public static Object createObjectNode(Type type) {
        return NodeWalker.createObjectNode(type);
    }

    /**
     * Creates a missing array node of the declared type, including Optional wrappers.
     */
    public static Object createArrayNode(Type type) {
        return NodeWalker.createArrayNode(type);
    }


    /**
     * Puts a value into an object node and returns the previous value when
     * the target shape exposes one.
     * <p>
     * For POJO representations, only settable declared properties can be written; unknown keys fail.
     * POJO property writes do not read back the old value and therefore return
     * {@code null}.
     */
    public static Object putInObject(Object node, String key, Object value) {
        return NodeWalker.putInObject(node, key, value);
    }

    /**
     * Removes a key from an object node and returns the previous value.
     * <p>
     * Removal is supported for Map/JsonObject. POJO fields are structural and
     * cannot be removed.
     */
    public static Object removeInObject(Object node, String key) {
        return NodeWalker.removeInObject(node, key);
    }

    /**
     * Computes and stores an object value when the current value is null.
     * <p>
     * Semantics follow {@link Map#computeIfAbsent(Object, Function)}: a non-null
     * current value is returned as-is; otherwise the mapping function is invoked,
     * and a non-null result is stored before being returned.
     */
    @SuppressWarnings("unchecked")
    public static <T> T computeIfAbsentInObject(Object node, String key, Function<String, T> computer) {
        return NodeWalker.computeIfAbsentInObject(node, key, computer);
    }

    /**
     * Sets at an existing index or appends when the index equals the array size.
     * <p>
     * For {@code List} and {@code JsonArray}: when {@code idx == size} the value is appended;
     * otherwise delegates to {@link #setInArray(Object, int, Object)} (which rejects out-of-range
     * indices). Negative indices are resolved by {@code setInArray}, not treated as append.
     *
     * @return the previous value at the index when replacing, or {@code null} when appending
     */
    public static Object putInArray(Object node, int idx, Object value) {
        return NodeWalker.putInArray(node, idx, value);
    }

    /**
     * Sets a value in an array node by index.
     * <p>
     * For List/JsonArray: only existing normalized indexes may be replaced.
     * For Java arrays: only in-range replacement is allowed. Negative indexes are
     * supported.
     */
    public static Object setInArray(Object node, int idx, Object value) {
        return NodeWalker.setInArray(node, idx, value);
    }

    /**
     * Appends a value to an array node.
     * <p>
     * Java arrays are fixed-size and therefore not appendable.
     */
    public static void addInArray(Object node, Object value) {
        NodeWalker.addInArray(node, value);
    }

    /**
     * Inserts a value at the given index of an array node.
     * <p>
     * Indexed insertion is supported by List, JsonArray and external arrays
     * that implement it. Java Set has no indexed access, and Java arrays
     * have fixed size.
     */
    public static void addInArray(Object node, int idx, Object value) {
        NodeWalker.addInArray(node, idx, value);
    }

    /**
     * Removes an element by index from an array node.
     * <p>
     * Negative indexes are supported for List. Java arrays and Set do not support
     * index-based removal.
     */
    public static Object removeInArray(Object node, int idx) {
        return NodeWalker.removeInArray(node, idx);
    }


}
