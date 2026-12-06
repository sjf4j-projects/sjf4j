package org.sjf4j;

import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.path.JsonPath;
import org.sjf4j.patch.Patches;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.Optionals;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Base class for OBNT containers.
 *
 * <p>{@link JsonObject} is an object node and {@link JsonArray} is an array
 * node. This class provides shared path accessors, conversion helpers,
 * traversal, and patch/merge utilities.
 */
public abstract class JsonContainer {

    /*
     * --------------------------------------------------------------
     * Binding Helpers
     * --------------------------------------------------------------
     */

    /**
     * Serializes this container to JSON.
     */
    public String toJson() {
        return Sjf4j.global().toJsonString(this);
    }

    /**
     * Serializes this container to YAML.
     */
    public String toYaml() {
        return Sjf4j.global().toYamlString(this);
    }

    /**
     * Converts this container into Java Properties.
     */
    public Properties toProperties() {
        return Sjf4j.global().toProperties(this);
    }

    /**
     * Structurally converts this container with {@link NodeMapper}.
     * When {@code deepCopy} is true, supported nested structures are copied
     * recursively; otherwise compatible values may be reused.
     */
    @SuppressWarnings("unchecked")
    public <T> T toNode(Class<T> clazz, boolean deepCopy) {
        Asserts.notNull(clazz, "clazz");
        return (T) NodeMapper.convert(this, clazz, deepCopy, NodeConfig.DEFAULT);
    }

    /**
     * Converts this container to its raw JSON-compatible representation.
     * Object and array nodes become maps and lists respectively; value bindings
     * are encoded using their configured codecs.
     */
    public Object toRaw() {
        return NodeMapper.convertToRaw(this, NodeConfig.DEFAULT);
    }



    /*
     * --------------------------------------------------------------
     * Base
     * --------------------------------------------------------------
     */

    /**
     * Compares this container with node-semantic equality.
     */
    public boolean nodeEquals(Object target) {
        return Nodes.equals(this, target);
    }

    /**
     * Returns a hash based on OBNT semantics.
     */
    public int nodeHash() {
        return Nodes.hash(this);
    }

    /**
     * Returns a debug string using node inspection output.
     */
    public String inspect() {
        return Nodes.inspect(this);
    }

    /**
     * Returns a structural shape string similar to {@link #inspect()}, but
     * without printing the actual value content.
     * <p>
     * Example: {@code JsonObject.of("name", "han", "age", 18).shape()} returns
     * {@code J{name=String, age=Integer}}.
     */
    public String shape() {
        return Nodes.shape(this);
    }

    /**
     * Returns {@link #inspect()} output for debugging and inspection.
     * This is not JSON serialization.
     */
    @Override
    public String toString() {
        return inspect();
    }

    /**
     * Removes JSON-null-valued members of mutable Map and JsonObject nodes recursively.
     * Declared POJO/JOJO properties and array positions are retained.
     */
    public void deepPruneNulls() {
        NodeWalker.walk(this, NodeWalker.WalkTarget.CONTAINER, NodeWalker.WalkOrder.BOTTOM_UP, -1,
                (path, node) -> {
                    Object container = Optionals.unwrapAll(node);
                    if (container instanceof Map) {
                        ((Map<?, ?>) container).entrySet().removeIf(e -> JsonType.of(e.getValue()).isNull());
                    } else if (container instanceof JsonObject) {
                        ((JsonObject) container).removeIf(e -> JsonType.of(e.getValue()).isNull());
                    }
                    return true;
                });
    }

    /*
     * --------------------------------------------------------------
     * By Path
     * --------------------------------------------------------------
     */

    /**
     * Checks if a value exists at the specified JSON path.
     *
     * @param path the JSON path to check
     * @return true if a value exists at the path, even it is null, false otherwise
     */
    public boolean containsByPath(String path) {
        return JsonPath.parse(path).contains(this);
    }

    /**
     * Returns true when the path exists and points to a non-null value.
     */
    public boolean hasNonNullByPath(String path) {
        return JsonPath.parse(path).hasNonNull(this);
    }

    // Object
    /**
     * Gets the value at the specified JSON path as an Object.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path, or null if it doesn't exist
     */
    public Object getNodeByPath(String path) {
        return JsonPath.parse(path).getNode(this);
    }
    
    /**
     * Gets the value at the specified JSON path as an Object, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist
     * @return the value at the path, or the default value if it doesn't exist
     */
    public Object getNodeByPath(String path, Object defaultValue) {
        return JsonPath.parse(path).getNode(this, defaultValue);
    }

    // String

    /**
     * Gets the value at the specified JSON path as a String.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a String, or null if it doesn't exist or can't be converted
     */
    public String getStringByPath(String path) {
        return JsonPath.parse(path).getString(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a String, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a String, or the default value if it doesn't exist or can't be converted
     */
    public String getStringByPath(String path, String defaultValue) {
        return JsonPath.parse(path).getString(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a String.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a String, or null if it doesn't exist
     */
    public String getAsStringByPath(String path) {
        return JsonPath.parse(path).getAsString(this);
    }

    // Number

    /**
     * Gets the value at the specified JSON path as a Number.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Number, or null if it doesn't exist or can't be converted
     */
    public Number getNumberByPath(String path) {
        return JsonPath.parse(path).getNumber(this);
    }

    /**
     * Gets the value at the specified JSON path as a Number, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a Number, or the default value if it doesn't exist or can't be converted
     */
    public Number getNumberByPath(String path, Number defaultValue) {
        return JsonPath.parse(path).getNumber(this, defaultValue);
    }

    /**
     * Converts the value at the specified JSON path to a Number.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Number, or null if it doesn't exist
     */
    public Number getAsNumberByPath(String path) {
        return JsonPath.parse(path).getAsNumber(this);
    }

    // Long

    /**
     * Gets the value at the specified JSON path as a Long.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Long, or null if it doesn't exist or can't be converted
     */
    public Long getLongByPath(String path) {
        return JsonPath.parse(path).getLong(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a long primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a long, or the default value if it doesn't exist or can't be converted
     */
    public long getLongByPath(String path, long defaultValue) {
        return JsonPath.parse(path).getLong(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Long.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Long, or null if it doesn't exist
     */
    public Long getAsLongByPath(String path) {
        return JsonPath.parse(path).getAsLong(this);
    }

    // Integer

    /**
     * Gets the value at the specified JSON path as an Integer.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as an Integer, or null if it doesn't exist or can't be converted
     */
    public Integer getIntByPath(String path) {
        return JsonPath.parse(path).getInt(this);
    }
    
    /**
     * Gets the value at the specified JSON path as an int primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as an int, or the default value if it doesn't exist or can't be converted
     */
    public int getIntByPath(String path, int defaultValue) {
        return JsonPath.parse(path).getInt(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to an Integer.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to an Integer, or null if it doesn't exist
     */
    public Integer getAsIntByPath(String path) {
        return JsonPath.parse(path).getAsInt(this);
    }

    // Short

    /**
     * Gets the value at the specified JSON path as a Short.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Short, or null if it doesn't exist or can't be converted
     */
    public Short getShortByPath(String path) {
        return JsonPath.parse(path).getShort(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a short primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a short, or the default value if it doesn't exist or can't be converted
     */
    public short getShortByPath(String path, short defaultValue) {
        return JsonPath.parse(path).getShort(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Short.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Short, or null if it doesn't exist
     */
    public Short getAsShortByPath(String path) {
        return JsonPath.parse(path).getAsShort(this);
    }

    // Byte

    /**
     * Gets the value at the specified JSON path as a Byte.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Byte, or null if it doesn't exist or can't be converted
     */
    public Byte getByteByPath(String path) {
        return JsonPath.parse(path).getByte(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a byte primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a byte, or the default value if it doesn't exist or can't be converted
     */
    public byte getByteByPath(String path, byte defaultValue) {
        return JsonPath.parse(path).getByte(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Byte.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Byte, or null if it doesn't exist
     */
    public Byte getAsByteByPath(String path) {
        return JsonPath.parse(path).getAsByte(this);
    }

    // Double

    /**
     * Gets the value at the specified JSON path as a Double.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Double, or null if it doesn't exist or can't be converted
     */
    public Double getDoubleByPath(String path) {
        return JsonPath.parse(path).getDouble(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a double primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a double, or the default value if it doesn't exist or can't be converted
     */
    public double getDoubleByPath(String path, double defaultValue) {
        return JsonPath.parse(path).getDouble(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Double.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Double, or null if it doesn't exist
     */
    public Double getAsDoubleByPath(String path) {
        return JsonPath.parse(path).getAsDouble(this);
    }

    // Float

    /**
     * Gets the value at the specified JSON path as a Float.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Float, or null if it doesn't exist or can't be converted
     */
    public Float getFloatByPath(String path) {
        return JsonPath.parse(path).getFloat(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a float primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a float, or the default value if it doesn't exist or can't be converted
     */
    public float getFloatByPath(String path, float defaultValue) {
        return JsonPath.parse(path).getFloat(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Float.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Float, or null if it doesn't exist
     */
    public Float getAsFloatByPath(String path) {
        return JsonPath.parse(path).getAsFloat(this);
    }

    // BigInteger

    /**
     * Gets the value at the specified JSON path as a BigInteger.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a BigInteger, or null if it doesn't exist or can't be converted
     */
    public BigInteger getBigIntegerByPath(String path) {
        return JsonPath.parse(path).getBigInteger(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a BigInteger, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a BigInteger, or the default value if it doesn't exist or can't be converted
     */
    public BigInteger getBigIntegerByPath(String path, BigInteger defaultValue) {
        return JsonPath.parse(path).getBigInteger(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a BigInteger.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a BigInteger, or null if it doesn't exist
     */
    public BigInteger getAsBigIntegerByPath(String path) {
        return JsonPath.parse(path).getAsBigInteger(this);
    }

    // BigDecimal

    /**
     * Gets the value at the specified JSON path as a BigDecimal.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a BigDecimal, or null if it doesn't exist or can't be converted
     */
    public BigDecimal getBigDecimalByPath(String path) {
        return JsonPath.parse(path).getBigDecimal(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a BigDecimal, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a BigDecimal, or the default value if it doesn't exist or can't be converted
     */
    public BigDecimal getBigDecimalByPath(String path, BigDecimal defaultValue) {
        return JsonPath.parse(path).getBigDecimal(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a BigDecimal.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a BigDecimal, or null if it doesn't exist
     */
    public BigDecimal getAsBigDecimalByPath(String path) {
        return JsonPath.parse(path).getAsBigDecimal(this);
    }

    // Boolean

    /**
     * Gets the value at the specified JSON path as a Boolean.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Boolean, or null if it doesn't exist or can't be converted
     */
    public Boolean getBooleanByPath(String path) {
        return JsonPath.parse(path).getBoolean(this);
    }
    
    /**
     * Gets the value at the specified JSON path as a boolean primitive, with a default value.
     *
     * @param path the JSON path to get the value from
     * @param defaultValue the value to return if the path doesn't exist or can't be converted
     * @return the value at the path as a boolean, or the default value if it doesn't exist or can't be converted
     */
    public boolean getBooleanByPath(String path, boolean defaultValue) {
        return JsonPath.parse(path).getBoolean(this, defaultValue);
    }
    
    /**
     * Converts the value at the specified JSON path to a Boolean.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Boolean, or null if it doesn't exist
     */
    public Boolean getAsBooleanByPath(String path) {
        return JsonPath.parse(path).getAsBoolean(this);
    }

    // Map

    /**
     * Gets the value at the specified JSON path as a Map.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a Map, or null if it doesn't exist or can't be converted
     */
    public Map<String, Object> getMapByPath(String path) {
        return JsonPath.parse(path).getMap(this);
    }

    /**
     * Converts the value at the specified JSON path to a Map.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a Map, or null if it doesn't exist
     */
    public <T> Map<String, T> getMapByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).getMap(this, clazz);
    }

    // JsonObject
    /**
     * Gets the value at the specified JSON path as a JsonObject.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a JsonObject, or null if it doesn't exist or can't be converted
     */
    public JsonObject getJsonObjectByPath(String path) {
        return JsonPath.parse(path).getJsonObject(this);
    }

    // JsonArray
    /**
     * Gets the value at the specified JSON path as a JsonArray.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a JsonArray, or null if it doesn't exist or can't be converted
     */
    public JsonArray getJsonArrayByPath(String path) {
        return JsonPath.parse(path).getJsonArray(this);
    }

    // List
    /**
     * Gets the value at the specified JSON path as a List.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as a List, or null if it doesn't exist or can't be converted
     */
    public List<Object> getListByPath(String path) {
        return JsonPath.parse(path).getList(this);
    }

    /**
     * Converts the value at the specified JSON path to a List.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to a List, or null if it doesn't exist
     */
    public <T> List<T> getListByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).getList(this, clazz);
    }

    // Array
    /**
     * Gets the value at the specified JSON path as a Array.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path as an Array, or null if it doesn't exist or can't be converted
     */
    public Object[] getArrayByPath(String path) {
        return JsonPath.parse(path).getArray(this);
    }

    /**
     * Converts the value at the specified JSON path to a Array.
     *
     * @param path the JSON path to get the value from
     * @return the value at the path converted to an Array, or null if it doesn't exist
     */
    public <T> T[] getArrayByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).getArray(this, clazz);
    }

    // Set
    /**
     * Returns a Set value by path using strict conversion.
     */
    public Set<Object> getSetByPath(String path) {
        return JsonPath.parse(path).getSet(this);
    }

    /**
     * Returns a typed Set value by path using strict conversion.
     */
    public <T> Set<T> getSetByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).getSet(this, clazz);
    }

    // Clazz

    /**
     * Returns a path value converted to the target type.
     */
    public <T> T getByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).get(this, clazz);
    }


    /**
     * Returns a path value converted to the inferred type.
     */
    @SafeVarargs
    public final <T> T getByPath(String path, T... reified) {
        return JsonPath.parse(path).get(this, reified);
    }

    /**
     * Returns a path value converted to target type leniently.
     */
    public <T> T getAsByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).getAs(this, clazz);
    }

    /**
     * Returns a path value converted to inferred type leniently.
     */
    @SafeVarargs
    public final <T> T getAsByPath(String path, T... reified) {
        return JsonPath.parse(path).getAs(this, reified);
    }
    
    // Put by path

    /**
     * Writes a value at the given path.
     * <p>
     * The parent container of the final segment must already exist. Indexed
     * array segments replace existing elements and append when the index equals
     * the array size; append path syntax remains the explicit append form.
     */
    public Object putByPath(String path, Object value) {
        return JsonPath.parse(path).put(this, value);
    }

    /**
     * Writes a value only when the parent container of the final path segment
     * already exists.
     *
     * @return the previous value when a write occurred, otherwise {@code null}
     */
    public Object putIfParentPresentByPath(String path, Object value) {
        return JsonPath.parse(path).putIfParentPresent(this, value);
    }

    /**
     * Ensures path containers exist and puts value.
     */
    public Object ensurePutByPath(String path, Object value) {
        return JsonPath.parse(path).ensurePut(this, value);
    }

    /**
     * Ensures the final path location exists, and writes only when the current
     * value is absent or {@code null}.
     * <p>
     * Object keys are written when missing or null. Array indexes are written
     * when the index equals the current size or the existing element is null;
     * indexes greater than the current size fail.
     */
    public Object ensurePutIfAbsentByPath(String path, Object value) {
        return JsonPath.parse(path).ensurePutIfAbsent(this, value);
    }

    public int computeByPath(String path, BiFunction<Object, Object, Object> computer) {
        return JsonPath.parse(path).compute(this, computer);
    }

    /**
     * Adds value at path using JSON Patch add semantics.
     */
    public void addByPath(String path, Object value) {
        JsonPath.parse(path).add(this, value);
    }

    /**
     * Replaces value at path using JSON Patch replace semantics.
     */
    public void replaceByPath(String path, Object value) {
        JsonPath.parse(path).replace(this, value);
    }

    /**
     * Removes value at path when present.
     */
    public void removeIfPresentByPath(String path) {
        JsonPath.parse(path).removeIfPresent(this);
    }

    /*
     * --------------------------------------------------------------
     * Find
     * --------------------------------------------------------------
     */

    /**
     * Finds all path matches converted to target type.
     */
    public <T> List<T> findByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).find(this, clazz);
    }

    /**
     * Finds all path matches.
     */
    @SuppressWarnings("unchecked")
    public <T> List<T> findByPath(String path, T... reified) {
        return JsonPath.parse(path).find(this, reified);
    }

    /**
     * Finds all path matches converted leniently.
     */
    public <T> List<T> findAsByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).findAs(this, clazz);
    }

    /*
     * --------------------------------------------------------------
     * Eval
     * --------------------------------------------------------------
     */

    /**
     * Evaluates path and converts result to target type.
     */
    public <T> T evalByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).eval(this, clazz);
    }

    /**
     * Evaluates a path and returns a single value or list result.
     */
    @SuppressWarnings("unchecked")
    public <T> T evalByPath(String path, T... reified) {
        return JsonPath.parse(path).eval(this, reified);
    }

    /**
     * Evaluates path and converts result leniently.
     */
    public <T> T evalAsByPath(String path, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        return JsonPath.parse(path).evalAs(this, clazz);
    }


    /*
     * --------------------------------------------------------------
     * Walk
     * --------------------------------------------------------------
     */

    /**
     * Walks all nodes with default traversal options.
     */
    public void walk(BiFunction<PathSegment, Object, Boolean> visitor) {
        NodeWalker.walk(this, visitor);
    }

    /**
     * Walks nodes with specified target, order, and max depth.
     */
    public void walk(NodeWalker.WalkTarget target, NodeWalker.WalkOrder order, int maxDepth,
                     BiFunction<PathSegment, Object, Boolean> visitor) {
        NodeWalker.walk(this, target, order, maxDepth, visitor);
    }

    /*
     * --------------------------------------------------------------
     * Patch
     * --------------------------------------------------------------
     */

    /**
     * Applies a JSON Patch document to this container.
     * <p>
     * Capture the return value when the patch may replace or remove the root document.
     */
    public Object apply(JsonPatch patch) {
        return patch.apply(this);
    }

    /**
     * Applies indexed deep merge to this container in place.
     * Object {@code null} is a normal assigned value. In array-to-array merge, non-final
     * {@code null} means skip that index and a final {@code null} means truncate the
     * target array to the preceding length, so {@code [null]} clears the array. When a
     * trailing-{@code null} array patch is assigned into a non-array slot, the stored value
     * is the same array without that sentinel.
     * {@code overwrite} controls replacement of existing non-null values; {@code deepCopy}
     * controls whether composite patch values are copied before assignment.
     */
    public void indexedMerge(Object mergePatch, boolean overwrite, boolean deepCopy) {
        Patches.indexedMerge(this, mergePatch, overwrite, deepCopy);
    }

}
