package org.sjf4j;

import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeStream;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Mutable array node in SJF4J's OBNT model.
 *
 * <p>{@link JsonArray} can be subclassed to define a JAJO, a Java representation
 * category that participates as an array node.
 *
 * <p>Its element storage is owned by this node. Constructors copy the outer
 * collection, while {@link #iterator()} exposes a mutable backing iterator
 * (including {@link Iterator#remove()}); nested values are still shared.
 *
 * <p>Element access and conversion are delegated to {@link Nodes}. Negative
 * indexes count from the end ({@code -1} is the last element). Out-of-range
 * reads return {@code null}; indexed add and set operations reject invalid
 * indexes. Getters with a default value use it for both absent and {@code null}
 * elements, but do not suppress conversion errors.
 */
public class JsonArray extends JsonContainer {

    /**
     * Stores array node elements.
     */
    protected transient ArrayList<Object> dynamicElements;

    /**
     * Creates an empty array node.
     */
    public JsonArray() {
        super();
    }

    /**
     * Creates JsonArray from literal element values. A {@code null} argument
     * array creates an empty array; an explicit {@code (Object) null} adds one
     * null element.
     */
    public static JsonArray of(Object... values) {
        JsonArray ja = new JsonArray();
        if (values != null) {
            for (Object value : values) {
                ja.add(value);
            }
        }
        return ja;
    }

    /**
     * Creates an array node by copying the outer elements of {@code list}.
     * An empty list creates an empty array; {@code null} is rejected. Later changes to
     * either outer container do not affect the other; nested values retain
     * their original references. JAJO subtypes validate non-null elements
     * against {@link #elementClass()} at construction time.
     *
     * @throws NullPointerException if {@code list} is null
     */
    public JsonArray(List<?> list) {
        this();
        Asserts.notNull(list, "list");
        if (!list.isEmpty()) {
            Class<?> elemClazz = elementClass();
            if (elemClazz == Object.class) {
                dynamicElements = new ArrayList<>(list);
            } else {
                dynamicElements = new ArrayList<>(list.size());
                int i = 0;
                for (Object v : list) {
                    if (v != null && !elemClazz.isInstance(v))
                        throw new NodeException("element type mismatch at [" + i + "]: expected " +
                                elemClazz.getName() + ", but was " + v.getClass().getName());
                    dynamicElements.add(v);
                    i++;
                }
            }
        }
    }


    /*
     * --------------------------------------------------------------
     * Object
     * --------------------------------------------------------------
     */

    /**
     * Returns the expected class of non-null elements. JAJO subtypes can
     * override this to restrict added, inserted, and replaced elements.
     */
    public Class<?> elementClass() {
        return Object.class;
    }

    /**
     * Returns the hash code value for this JsonArray.
     */
    @Override
    public int hashCode() {
        return dynamicElements == null || dynamicElements.isEmpty() ? 0 : dynamicElements.hashCode();
    }

    /**
     * Compares arrays by runtime type and element sequence.
     */
    @Override
    public boolean equals(Object target) {
        if (target == this) return true;
        if (target == null || target.getClass() != this.getClass()) return false;
        JsonArray targetJa = (JsonArray) target;
        int size = this.size();
        if (size != targetJa.size()) return false;
        if (size == 0) {
            return true;
        } else {
            return Objects.equals(this.dynamicElements, targetJa.dynamicElements);
        }
    }

    /**
     * Returns the number of elements in this JsonArray.
     */
    public int size() {
        return dynamicElements == null ? 0 : dynamicElements.size();
    }

    /**
     * Returns true if this array has no elements.
     */
    public boolean isEmpty() {
        return dynamicElements == null || dynamicElements.isEmpty();
    }

    /**
     * Returns a mutable shallow element snapshot; element references are preserved.
     */
    public List<Object> toList() {
        NodeWalker.forEachArray(this, (index, value) -> {});
        return dynamicElements == null ? new ArrayList<>() : new ArrayList<>(dynamicElements);
    }

    /**
     * Returns a typed List of elements.
     */
    public <T> List<T> toList(Class<T> clazz) {
        return NodeMapper.toList(this, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Returns the elements as an Object array.
     */
    public Object[] toArray() {
        NodeWalker.forEachArray(this, (index, value) -> {});
        return dynamicElements == null ? new Object[0] : dynamicElements.toArray();
    }

    /**
     * Returns the elements as a typed array.
     */
    public <T> T[] toArray(Class<T> clazz) {
        return NodeMapper.toArray(this, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Returns the elements as a Set.
     */
    public Set<Object> toSet() {
        NodeWalker.forEachArray(this, (index, value) -> {});
        return dynamicElements == null ? new LinkedHashSet<>() : new LinkedHashSet<>(dynamicElements);
    }

    /**
     * Returns the elements as a typed Set.
     */
    public <T> Set<T> toSet(Class<T> clazz) {
        return NodeMapper.toSet(this, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Performs the action for each index/value pair.
     */
    public void forEach(IdxConsumer<Object> action) {
        if (dynamicElements == null) return;
        for (int i = 0; i < dynamicElements.size(); i++) {
            action.accept(i, dynamicElements.get(i));
        }
    }

    /**
     * Returns whether any index/value pair matches the predicate.
     */
    public boolean anyMatch(IdxPredicate<Object> predicate) {
        if (dynamicElements == null) return false;
        for (int i = 0; i < dynamicElements.size(); i++) {
            if (predicate.test(i, dynamicElements.get(i))) return true;
        }
        return false;
    }

    /**
     * Returns a mutable iterator backed by the internal array. Removing an
     * element through the iterator also removes it from this JsonArray.
     */
    public Iterator<Object> iterator() {
        if (dynamicElements == null) return Collections.emptyIterator();
        return dynamicElements.iterator();
    }

    /**
     * Normalizes negative indices against array size.
     */
    private int _pos(int idx) {
        return idx < 0 ? size() + idx : idx;
    }

    /**
     * Returns true if the index is within bounds.
     * <p>
     * Negative indexes are normalized from array tail.
     */
    public boolean containsIndex(int idx) {
        idx = _pos(idx);
        return idx >= 0 && idx < size();
    }

    /**
     * Returns true if the index exists and its JSON-semantic value is non-null.
     */
    public boolean hasNonNull(int idx) {
        return !JsonType.of(getNode(idx)).isNull();
    }

    /**
     * Returns true if the array contains the given value.
     */
    public boolean containsValue(Object value) {
        if (dynamicElements == null) return false;
        for (int i = 0, len = dynamicElements.size(); i < len; i++) {
            if (Objects.equals(dynamicElements.get(i), value)) {
                return true;
            }
        }
        return false;
    }


    /*
     * --------------------------------------------------------------
     * JSON Binding
     * --------------------------------------------------------------
     */

    /**
     * Parses a JSON string into a JsonArray.
     */
    public static JsonArray fromJson(String input) {
        return Sjf4j.global().fromJson(input, JsonArray.class);
    }

    /*
     * --------------------------------------------------------------
     * YAML Binding
     * --------------------------------------------------------------
     */

    /**
     * Parses a YAML string into a JsonArray.
     */
    public static JsonArray fromYaml(String input) {
        return Sjf4j.global().fromYaml(input, JsonArray.class);
    }

    /*
     * --------------------------------------------------------------
     * Structural Conversion
     * --------------------------------------------------------------
     */

    /**
     * Structurally converts a value to a JsonArray.
     */
    public static JsonArray fromNode(Object node) {
        return (JsonArray) NodeMapper.convert(node, JsonArray.class, false, NodeConfig.DEFAULT);
    }


    /*
     * --------------------------------------------------------------
     * Getter
     * --------------------------------------------------------------
     */
    /**
     * Strict getter helper. When {@code containerType} is non-null the message
     * includes the container name; for non-container value types pass {@code null}.
     */
    private NodeException _strict(int idx, Class<?> elementType, Class<?> containerType, Exception cause) {
        String msg = containerType == null
                ? "cannot get " + elementType.getName() + " at [" + idx + "]"
                : "cannot get " + containerType.getName() + " with element type " +
                        elementType.getName() + " at [" + idx + "]";
        if (cause instanceof BindingException) {
            BindingException binding = (BindingException) cause;
            if (binding.hasPathSegment()) return binding;
            return new BindingException(msg + ": " + binding.getMessage(),
                    new PathSegment.Index(PathSegment.Root.INSTANCE, idx), binding);
        }
        return new NodeException(msg, cause);
    }

    /**
     * Lenient getter helper for value types only.
     */
    private NodeException _lenient(int idx, Class<?> type, Exception cause) {
        String message = "cannot coerce to " + type.getName() + " at [" + idx + "]";
        if (cause instanceof BindingException) {
            BindingException binding = (BindingException) cause;
            if (binding.hasPathSegment()) return binding;
            return new BindingException(message + ": " + binding.getMessage(),
                    new PathSegment.Index(PathSegment.Root.INSTANCE, idx), binding);
        }
        return new NodeException(message, cause);
    }


    /**
     * Returns the OBNT value at the given index or {@code null} when out of range.
     * <p>
     * Supports negative indexes ({@code -1} means last element).
     */
    public Object getNode(int idx) {
        int pidx = _pos(idx);
        if (pidx >= 0 && pidx < size()) {
            return dynamicElements.get(pidx);
        } else {
            return null;
        }
    }
    /**
     * Returns the OBNT value at the given index, or the default when the
     * index is out of range or the element's JSON-semantic value is null.
     */
    public Object getNode(int idx, Object defaultValue) {
        Object value = getNode(idx);
        return JsonType.of(value).isNull() ? defaultValue : value;
    }

    /**
     * Returns a String value using strict conversion.
     */
    public String getString(int idx) {
        try {
            return NodeMapper.toString(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, String.class, null, e);
        }
    }
    /**
     * Returns a String value or the default value when missing.
     */
    public String getString(int idx, String defaultValue) {
        String value = getString(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a String value using lenient conversion.
     */
    public String getAsString(int idx) {
        try {
            Object value = getNode(idx);
            return NodeMapper.asString(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, String.class, e);
        }
    }

    /**
     * Returns a Number value using strict conversion.
     */
    public Number getNumber(int idx) {
        try {
            return NodeMapper.toNumber(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Number.class, null, e);
        }
    }

    /**
     * Returns a Number value or the default value when missing.
     */
    public Number getNumber(int idx, Number defaultValue) {
        Number value = getNumber(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Number value using lenient conversion.
     */
    public Number getAsNumber(int idx) {
        try {
            return NodeMapper.asNumber(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Number.class, e);
        }
    }

    /**
     * Returns a Long value using strict conversion.
     */
    public Long getLong(int idx) {
        try {
            return NodeMapper.toLong(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Long.class, null, e);
        }
    }

    /**
     * Returns a Long value or the default value when missing.
     */
    public long getLong(int idx, long defaultValue) {
        Long value = getLong(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Long value using lenient conversion.
     */
    public Long getAsLong(int idx) {
        try {
            return NodeMapper.asLong(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Long.class, e);
        }
    }

    /**
     * Returns an Integer value using strict conversion.
     */
    public Integer getInt(int idx) {
        try {
            return NodeMapper.toInt(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Integer.class, null, e);
        }
    }

    /**
     * Returns an Integer value or the default value when missing.
     */
    public int getInt(int idx, int defaultValue) {
        Integer value = getInt(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns an Integer value using lenient conversion.
     */
    public Integer getAsInt(int idx) {
        try {
            return NodeMapper.asInt(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Integer.class, e);
        }
    }

    /**
     * Returns a Short value using strict conversion.
     */
    public Short getShort(int idx) {
        try {
            return NodeMapper.toShort(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Short.class, null, e);
        }
    }

    /**
     * Returns a Short value or the default value when missing.
     */
    public short getShort(int idx, short defaultValue) {
        Short value = getShort(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Short value using lenient conversion.
     */
    public Short getAsShort(int idx) {
        try {
            return NodeMapper.asShort(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Short.class, e);
        }
    }

    /**
     * Returns a Byte value using strict conversion.
     */
    public Byte getByte(int idx) {
        try {
            return NodeMapper.toByte(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Byte.class, null, e);
        }
    }

    /**
     * Returns a Byte value or the default value when missing.
     */
    public byte getByte(int idx, byte defaultValue) {
        Byte value = getByte(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Byte value using lenient conversion.
     */
    public Byte getAsByte(int idx) {
        try {
            return NodeMapper.asByte(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Byte.class, e);
        }
    }

    /**
     * Returns a Double value using strict conversion.
     */
    public Double getDouble(int idx) {
        try {
            return NodeMapper.toDouble(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Double.class, null, e);
        }
    }

    /**
     * Returns a Double value or the default value when missing.
     */
    public double getDouble(int idx, double defaultValue) {
        Double value = getDouble(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Double value using lenient conversion.
     */
    public Double getAsDouble(int idx) {
        try {
            return NodeMapper.asDouble(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Double.class, e);
        }
    }

    /**
     * Returns a Float value using strict conversion.
     */
    public Float getFloat(int idx) {
        try {
            return NodeMapper.toFloat(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Float.class, null, e);
        }
    }

    /**
     * Returns a Float value or the default value when missing.
     */
    public float getFloat(int idx, float defaultValue) {
        Float value = getFloat(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Float value using lenient conversion.
     */
    public Float getAsFloat(int idx) {
        try {
            return NodeMapper.asFloat(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Float.class, e);
        }
    }

    /**
     * Returns a BigInteger value using strict conversion.
     */
    public BigInteger getBigInteger(int idx) {
        try {
            return NodeMapper.toBigInteger(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, BigInteger.class, null, e);
        }
    }

    /**
     * Returns a BigInteger value or the default value when missing.
     */
    public BigInteger getBigInteger(int idx, BigInteger defaultValue) {
        BigInteger value = getBigInteger(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a BigInteger value using lenient conversion.
     */
    public BigInteger getAsBigInteger(int idx) {
        try {
            return NodeMapper.asBigInteger(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, BigInteger.class, e);
        }
    }

    /**
     * Returns a BigDecimal value using strict conversion.
     */
    public BigDecimal getBigDecimal(int idx) {
        try {
            return NodeMapper.toBigDecimal(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, BigDecimal.class, null, e);
        }
    }

    /**
     * Returns a BigDecimal value or the default value when missing.
     */
    public BigDecimal getBigDecimal(int idx, BigDecimal defaultValue) {
        BigDecimal value = getBigDecimal(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a BigDecimal value using lenient conversion.
     */
    public BigDecimal getAsBigDecimal(int idx) {
        try {
            return NodeMapper.asBigDecimal(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, BigDecimal.class, e);
        }
    }

    /**
     * Returns a Boolean value using strict conversion.
     */
    public Boolean getBoolean(int idx) {
        try {
            return NodeMapper.toBoolean(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Boolean.class, null, e);
        }
    }

    /**
     * Returns a Boolean value or the default value when missing.
     */
    public boolean getBoolean(int idx, boolean defaultValue) {
        Boolean value = getBoolean(idx);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Boolean value using lenient conversion.
     */
    public Boolean getAsBoolean(int idx) {
        try {
            return NodeMapper.asBoolean(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, Boolean.class, e);
        }
    }

    /**
     * Returns a JsonObject value using strict conversion. A Map value is
     * copied at the outer level; an existing JsonObject is returned as-is.
     */
    public JsonObject getJsonObject(int idx) {
        try {
            return NodeMapper.toJsonObject(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, JsonObject.class, null, e);
        }
    }

    /**
     * Returns a Map value using strict conversion.
     */
    public Map<String, Object> getMap(int idx) {
        try {
            return NodeMapper.toMap(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Map.class, null, e);
        }
    }

    /**
     * Returns a typed Map value using strict conversion.
     */
    public <T> Map<String, T> getMap(int idx, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        try {
            return NodeMapper.toMap(getNode(idx), clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, clazz, Map.class, e);
        }
    }

    /**
     * Returns a JsonArray value using strict conversion. A List value is
     * copied at the outer level; an existing JsonArray is returned as-is.
     */
    public JsonArray getJsonArray(int idx) {
        try {
            return NodeMapper.toJsonArray(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, JsonArray.class, null, e);
        }
    }

    /**
     * Returns a List value using strict conversion.
     */
    public List<Object> getList(int idx) {
        try {
            return NodeMapper.toList(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, List.class, null, e);
        }
    }

    /**
     * Returns a typed List value using strict conversion.
     */
    public <T> List<T> getList(int idx, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        try {
            return NodeMapper.toList(getNode(idx), clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, clazz, List.class, e);
        }
    }

    /**
     * Returns an Object array using strict conversion.
     */
    public Object[] getArray(int idx) {
        try {
            return NodeMapper.toArray(getNode(idx), NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, Object[].class, null, e);
        }
    }

    /**
     * Returns a typed array using strict conversion.
     */
    public <T> T[] getArray(int idx, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        try {
            return NodeMapper.toArray(getNode(idx), clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, clazz, Object[].class, e);
        }
    }

    /**
     * Returns a value converted to the given type.
     */
    public <T> T get(int idx, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        try {
            return NodeMapper.to(getNode(idx), clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(idx, clazz, null, e);
        }
    }

    /**
     * Returns a value converted to the inferred type.
     *
     * @throws IllegalArgumentException if {@code reified} is nonempty
     * @throws NullPointerException if {@code reified} is null
     */
    @SuppressWarnings("unchecked")
    public <T> T get(int idx, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return get(idx, clazz);
    }

    /**
     * Returns a value using lenient conversion.
     */
    public <T> T getAs(int idx, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        try {
            return NodeMapper.as(getNode(idx), clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(idx, clazz, e);
        }
    }

    /**
     * Returns a value using lenient conversion with inferred type.
     *
     * @throws IllegalArgumentException if {@code reified} is nonempty
     * @throws NullPointerException if {@code reified} is null
     */
    @SuppressWarnings("unchecked")
    public <T> T getAs(int idx, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return getAs(idx, clazz);
    }

    /*
     * --------------------------------------------------------------
     * Adder
     * --------------------------------------------------------------
     */

    /**
     * Appends an element to the array.
     */
    public void add(Object object) {
        if (object != null && !elementClass().isInstance(object))
            throw new NodeException("cannot add element of type '" + object.getClass().getName() +
                    "' to JsonArray with element type '" + elementClass().getName() + "'");

        if (dynamicElements == null) dynamicElements = new ArrayList<>();
        dynamicElements.add(object);
    }

    /**
     * Appends an element only when its JSON-semantic value is non-null.
     */
    public void addNonNull(Object object) {
        if (!JsonType.of(object).isNull()) add(object);
    }

    /**
     * Appends literal values in order.
     * <p>
     * Each argument becomes one array element. This method does not flatten
     * nested arrays or collections; use {@link #addAll(Object)} to copy from an
     * array node representation.
     */
    public void append(Object... values) {
        if (values == null) return;
        for (Object value : values) add(value);
    }

    /**
     * Inserts an element at the given index.
     * <p>
     * Supports negative indexes after normalization. Valid insertion range is
     * {@code [0, size]}.
     */
    public void add(int idx, Object object) {
        if (object != null && !elementClass().isInstance(object))
            throw new NodeException("cannot add element of type '" + object.getClass().getName() +
                    "' to JsonArray with element type '" + elementClass().getName() + "'");

        int pidx = _pos(idx);
        if (pidx < 0 || pidx > size()) {
            throw new NodeException("cannot add at index " + idx + " in JsonArray of size " + size());
        }

        if (dynamicElements == null) dynamicElements = new ArrayList<>();
        dynamicElements.add(pidx, object);
    }

    /**
     * Replaces the element at the given index.
     * <p>
     * Supports negative indexes after normalization. Valid replacement range is
     * {@code [0, size-1]}.
     */
    public Object set(int idx, Object object) {
        if (object != null && !elementClass().isInstance(object))
            throw new NodeException("cannot set element of type '" + object.getClass().getName() +
                    "' in JsonArray with element type '" + elementClass().getName() + "'");

        int pidx = _pos(idx);
        if (pidx < 0 || pidx >= size()) {
            throw new NodeException("cannot set at index " + idx + " in JsonArray of size " + size());
        }
        if (dynamicElements == null) dynamicElements = new ArrayList<>();
        return dynamicElements.set(pidx, object);
    }

    /**
     * Sets a value only when the current element is {@code null}. The index
     * must exist; an out-of-range index is not an append operation.
     */
    public Object setIfAbsent(int idx, Object object) {
        Object old = getNode(idx);
        if (old == null) {
            return set(idx, object);
        }
        return old;
    }

    /**
     * Copies all elements from the given array node representation.
     * <p>
     * Supported inputs follow {@link Nodes#forEachArray(Object, IdxConsumer)}:
     * {@link List}, {@link JsonArray}, Java arrays, {@link Set}, and supported
     * backend-native tree representations that participate as array nodes.
     * Values are appended through {@link #add(Object)} without deep recursion, so
     * nested child values may still be shared with the source.
     * The source elements are captured before appending, allowing this array or
     * its backing element list to be passed as the source.
     */
    public void addAll(Object node) {
        if (node == null) return;
        Object[] values = NodeMapper.toArray(node, NodeConfig.DEFAULT);
        if (values == null) return;
        for (Object value : values) add(value);
    }


    /**
     * Removes the element at the given index.
     * <p>
     * Supports negative indexes after normalization.
     */
    public Object remove(int idx) {
        if (dynamicElements == null) return null;
        int pidx = _pos(idx);
        if (pidx < 0 || pidx >= size()) {
            throw new NodeException("cannot remove at index " + idx + " in JsonArray of size " + size());
        }
        return dynamicElements.remove(pidx);
    }

    /**
     * Removes all elements from the array.
     */
    public void clear() {
        if (dynamicElements == null) return;
        dynamicElements.clear();
    }

    /*
     * --------------------------------------------------------------
     * Stream
     * --------------------------------------------------------------
     */

    /**
     * Returns a stream wrapper for this array.
     */
    public NodeStream<JsonArray> stream() {
        return NodeStream.of(this);
    }

    /*
     * --------------------------------------------------------------
     * Copy
     * --------------------------------------------------------------
     */

    /**
     * Creates a shallow copy of this JsonArray.
     * <p>
     * Plain {@link JsonArray} instances copy their list entries; nested values are
     * shared. JAJO subtypes fall back to {@link Nodes#copy(Object)} so subtype
     * element rules and construction semantics remain intact.
     */
    public JsonArray copy() {
        if (getClass() == JsonArray.class) {
            NodeWalker.forEachArray(this, (index, value) -> {});
            return dynamicElements == null ? new JsonArray() : new JsonArray(dynamicElements);
        }
        return NodeMapper.copy(this);
    }

    /**
     * Creates a deep copy of this JsonArray.
     * <p>
     * Delegates to {@link Sjf4j#deepCopy} and {@link NodeMapper}; array
     * elements are copied structurally. Unsupported nested values can cause
     * binding to fail rather than being copied.
     */
    public JsonArray deepCopy() {
        return Sjf4j.global().deepCopy(this);
    }

}
