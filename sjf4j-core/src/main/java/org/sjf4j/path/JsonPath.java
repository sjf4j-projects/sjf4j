package org.sjf4j.path;

import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonType;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.JsonObject;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Types;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.Optionals;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * JSONPath/JSON Pointer execution engine for OBNT values.
 *
 * <p>JsonPath parses a textual path expression into a chain of {@link PathSegment}
 * tokens and then evaluates the path against an OBNT object node, array node, or
 * value node. It supports both:
 * <ul>
 *   <li>a JSONPath subset: root/current, name/index, wildcard, descendant,
 *       union, slice, filter, append, and function tokens</li>
 *   <li>a JSON Pointer subset: empty root, slash-delimited escaped tokens, and
 *       nonnegative 32-bit array indexes. {@code -} is reserved for append writes.</li>
 * </ul>
 *
 * <p>Read operations do not actively write the input graph. Invoked getters,
 * registered functions, and extensions can have side effects. Single-location
 * reads return {@code null} for missing locations and explicit Java {@code null};
 * other stored representations of JSON null, such as {@code Optional.empty()} or
 * backend-native null nodes, are returned unchanged. Use {@link #contains(Object)}
 * to distinguish missing locations. {@link #find(Object, Class)} omits missing
 * locations while retaining present null matches. Untyped query results preserve
 * stored Java values; typed overloads convert them to the requested type. Navigation
 * and expression evaluation use JSON-semantic shapes without replacing the stored representation.
 * Sets support traversal, but index and slice selectors do not select Set members.
 *
 * <p>Writes mutate only addressed containers in the supplied graph; they do not
 * replace a root reference. Object writes upsert {@link Map}/{@link JsonObject}
  * members, including dynamic JOJO members; ordinary POJO writes require a settable
 * declared property. Array writes are limited by
 * the underlying representation: lists and {@link JsonArray} can append, Java
 * arrays cannot, and sets do not support indexed writes. Multi-match paths are
 * settable only by {@link #compute(Object, BiFunction)}.
 */
public class JsonPath {

    /**
     * The raw path expression string.
     */
    protected final String raw;

    protected final PathSegment[] segments;

    protected final boolean singleGet;
    protected final boolean singlePut;
    protected final boolean singleEval;
    protected final int appendCount;
    protected final int paramCount;

    /**
     * Creates a copy of an existing JsonPath instance.
     *
     * @param target the JsonPath to copy
     */
    protected JsonPath(JsonPath target) {
        this.raw = target.raw;
        this.segments = new PathSegment[target.segments.length];
        System.arraycopy(target.segments, 0, segments, 0, segments.length);
        this.singleGet = target.singleGet;
        this.singlePut = target.singlePut;
        this.singleEval = target.singleEval;
        this.appendCount = target.appendCount;
        this.paramCount = target.paramCount;
    }

    protected JsonPath(String raw, PathSegment[] segments) {
        if (segments.length == 0) throw new NodeException("segments must not be empty");
        this.raw = raw;
        this.segments = segments;

        int len = segments.length;
        boolean isSingleGet = true;
        boolean isSinglePut = true;
        boolean isSingleEval = len > 1 && segments[len - 1] instanceof PathSegment.Function;
        int appendCount = 0;
        int paramCount = 0;
        for (int i = 0; i < len; i++) {
            PathSegment ps = segments[i];
            if (ps instanceof PathSegment.Append) {
                appendCount++;
            }
            if (ps instanceof PathSegment.Param) {
                paramCount++;
            }
            if (!(ps instanceof PathSegment.Root || ps instanceof PathSegment.Current || ps instanceof PathSegment.Name || ps instanceof PathSegment.Index
                    || ps instanceof PathSegment.Param
                    || (ps instanceof PathSegment.Append
                        && ((PathSegment.Append) ps).pointerRaw != null))) {
                isSingleGet = false;
                if (i < len - 1) {
                    isSingleEval = false;
                }
                if (!(ps instanceof PathSegment.Append)) {
                    isSinglePut = false;
                }
            }
            if (ps instanceof PathSegment.Current) {
                isSinglePut = false;
            }
        }
        this.singleGet = isSingleGet;
        this.singlePut = isSinglePut;
        this.singleEval = isSingleEval;
        this.appendCount = appendCount;
        this.paramCount = paramCount;
    }

    /**
     * Parses a JSONPath or JSON Pointer expression into executable segments.
     * <p>
     * Empty input resolves to root. Expressions starting with {@code /} are
     * parsed as JSON Pointer; others are parsed as the supported JSONPath subset.
     * Leading and trailing whitespace is removed before either syntax is parsed.
     */
    public static JsonPath parse(String expr) {
        return parse(expr, RegexEngine.DEFAULT);
    }

    /**
     * Parses a path with the given engine for regex literals and match/search
     * functions, including nested filter paths. Constant regexes are compiled
     * during parsing; dynamic function arguments are compiled during evaluation.
     */
    public static JsonPath parse(String expr, RegexEngine engine) {
        Asserts.notNull(expr, "expr");
        Asserts.notNull(engine, "engine");
        expr = expr.trim();
        PathSegment[] segments;
        if (expr.isEmpty()) {
            segments = new PathSegment[]{PathSegment.Root.INSTANCE};
        } else if (expr.startsWith("/")) {
            segments = PathSyntax.parsePointer(expr);
        } else {
            segments = PathSyntax.parsePath(expr, engine);
        }
        return new JsonPath(expr, segments);
    }

    /**
     * Converts the path tokens back to a JSON Path expression string.
     *
     * @return the JSON Path expression string
     */
    public String toExpr() {
        return PathSyntax.toPathExpr(segments);
    }

    /**
     * Converts the path tokens to a JSON Pointer expression string.
     * Only segments representable as pointer tokens can be formatted this way;
     * wildcard, filter, and other JSONPath-only segments fail.
     *
     * @return the JSON Pointer expression string
     */
    public String toPointerExpr() {
        return PathSyntax.toPointerExpr(segments);
    }

    /**
     * Returns the length of the path (number of tokens).
     *
     * @return the depth of the path
     */
    public int length() {
        return segments.length;
    }

    /**
     * Returns the parsed path segments in stored order.
     * <p>
     * The returned array is the internal segment array and is not copied;
     * callers must not change it. Use {@link #copy()} for a separate path.
     */
    public PathSegment[] segments() {
        return segments;
    }

    /**
     * Returns the string representation of the path.
     *
     * @return the raw path expression if available, otherwise the generated expression
     */
    @Override
    public String toString() {
        return raw == null ? toExpr() : raw;
    }

    /**
     * Creates a copy of this JsonPath instance.
     *
     * @return a new JsonPath instance with the same tokens
     */
    public JsonPath copy() {
        return new JsonPath(this);
    }

    /**
     * Returns whether this path starts from root segment.
     * <p>
     * This is true for JSONPath expressions like {@code $.a} and JSON Pointer
     * expressions like {@code /a}.
     */
    public boolean rooted() {
        return segments[0] instanceof PathSegment.Root;
    }

    /**
     * Returns the first non-root token in the path.
     * <p>
     * For a root-only path, returns {@code null}.
     *
     * @return the first segment after {@link PathSegment.Root}, or {@code null}
     */
    public PathSegment head() {
        return segments.length > 1 ? segments[1] : null;
    }

    /**
     * Returns the last token in the path.
     * <p>
     * For a root-only path, this returns {@link PathSegment.Root}.
     *
     * @return the terminal path segment
     */
    public PathSegment tail() {
        return segments[segments.length - 1];
    }

    /**
     * Returns whether the path consists only of root/current, name, index,
     * or parameter segments. Parameter segments require generated binding and
     * cannot be resolved by ordinary {@code JsonPath} reads.
     */
    public boolean isSingleGet() {
        return singleGet;
    }

    /**
     * Returns whether this path is statically classified for a single put.
     * <p>
     * Root, Name, Index, Append, and Param segments qualify. Current makes this
     * false even though direct writes such as {@code @.a} can execute. Public
     * JsonPath execution does not resolve Param segments, so a path containing one
     * is not directly executable.
     */
    public boolean isSinglePut() {
        return singlePut;
    }

    /**
     * Returns the number of append segments in this path.
     * <p>
     * Append segments come from JSONPath {@code [+]} or JSON Pointer {@code /-}.
     */
    public int appendCount() {
        return appendCount;
    }

    /** Returns the number of annotation-bound parameter segments. */
    public int paramCount() {
        return paramCount;
    }

    /*
     * --------------------------------------------------------------
     * Find
     * --------------------------------------------------------------
     */

    /**
     * Returns the value at a single-location path.
     * <p>
     * Missing locations return {@code null}; matched locations retain their stored Java value,
     * including wrappers that represent JSON null. No conversion is performed.
     * Broad path tokens are not collected by this method; use {@link #find(Object, Class)}
     * or {@link #eval(Object, Class)} for multi-match evaluation.
     *
     * @param container the JSON container to search
     * @return the matched node, or {@code null} when unresolved
     */
    public Object getNode(Object container) {
        if (container == null) return null;
        Object value = _findOne(container, 1, segments.length, new NodeWalker.Access());
        return value == NodeWalker.MISSING ? null : value;
    }

    /**
     * Returns a single-location value or the default value for missing or null.
     *
     * @param container the JSON container to search
     * @param defaultValue the value to return if the path is missing or null
     * @return the matched value, or the default for a missing or null value
     */
    public Object getNode(Object container, Object defaultValue) {
        Object value = getNode(container);
        return JsonType.of(value).isNull() ? defaultValue : value;
    }

    private NodeException _strict(Object container, Object value, String target, Exception cause) {
        if (cause instanceof RegexRejectedException) return (RegexRejectedException) cause;
        String message = "cannot get " + target + " from path '" + this + "': container=" +
                Types.name(container) + ", value=" + Types.name(value);
        if (cause instanceof BindingException) {
            BindingException binding = (BindingException) cause;
            if (binding.hasPathSegment()) return binding;
            if (value != null && _hasExactTargetPath()) {
                return new BindingException(message + ": " + binding.getMessage(), tail(), binding);
            }
            return new BindingException(message + ": " + binding.getMessage(), binding);
        }
        return new NodeException(message, cause);
    }

    private NodeException _lenient(Object container, Object value, String target, Exception cause) {
        if (cause instanceof RegexRejectedException) return (RegexRejectedException) cause;
        String message = "cannot coerce value at path '" + this + "' to " + target + ": container=" +
                Types.name(container) + ", value=" + Types.name(value);
        if (cause instanceof BindingException) {
            BindingException binding = (BindingException) cause;
            if (binding.hasPathSegment()) return binding;
            if (value != null && _hasExactTargetPath()) {
                return new BindingException(message + ": " + binding.getMessage(), tail(), binding);
            }
            return new BindingException(message + ": " + binding.getMessage(), binding);
        }
        return new NodeException(message, cause);
    }

    private boolean _hasExactTargetPath() {
        if (!(segments[0] instanceof PathSegment.Root)) return false;
        for (int i = 1; i < segments.length; i++) {
            PathSegment ps = segments[i];
            if (ps instanceof PathSegment.Name) continue;
            if (ps instanceof PathSegment.Index && ((PathSegment.Index) ps).index >= 0) continue;
            return false;
        }
        return true;
    }

    /**
     * Returns a String at this path using strict conversion.
     */
    public String getString(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toString(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "String", e);
        }
    }

    /**
     * Returns a String at this path or the default value when missing.
     */
    public String getString(Object container, String defaultValue) {
        String value = getString(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a String at this path using lenient conversion.
     */
    public String getAsString(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asString(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "String", e);
        }
    }

    /**
     * Returns a Number at this path using strict conversion.
     */
    public Number getNumber(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toNumber(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Number", e);
        }
    }

    /**
     * Returns a Number at this path or the default value when missing.
     */
    public Number getNumber(Object container, Number defaultValue) {
        Number value = getNumber(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Number at this path using lenient conversion.
     */
    public Number getAsNumber(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asNumber(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Number", e);
        }
    }

    /**
     * Returns a Long at this path using strict conversion.
     */
    public Long getLong(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toLong(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Long", e);
        }
    }

    /**
     * Returns a Long at this path or the default value when missing.
     */
    public long getLong(Object container, long defaultValue) {
        Long value = getLong(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Long at this path using lenient conversion.
     */
    public Long getAsLong(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asLong(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Long", e);
        }
    }

    /**
     * Returns an Integer at this path using strict conversion.
     */
    public Integer getInt(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toInt(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Integer", e);
        }
    }

    /**
     * Returns an Integer at this path or the default value when missing.
     */
    public int getInt(Object container, int defaultValue) {
        Integer value = getInt(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns an Integer at this path using lenient conversion.
     */
    public Integer getAsInt(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asInt(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Integer", e);
        }
    }

    /**
     * Returns a Short at this path using strict conversion.
     */
    public Short getShort(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toShort(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Short", e);
        }
    }

    /**
     * Returns a Short at this path or the default value when missing.
     */
    public short getShort(Object container, short defaultValue) {
        Short value = getShort(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Short at this path using lenient conversion.
     */
    public Short getAsShort(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asShort(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Short", e);
        }
    }

    /**
     * Returns a Byte at this path using strict conversion.
     */
    public Byte getByte(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toByte(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Byte", e);
        }
    }

    /**
     * Returns a Byte at this path or the default value when missing.
     */
    public byte getByte(Object container, byte defaultValue) {
        Byte value = getByte(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Byte at this path using lenient conversion.
     */
    public Byte getAsByte(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asByte(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Byte", e);
        }
    }

    /**
     * Returns a Double at this path using strict conversion.
     */
    public Double getDouble(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toDouble(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Double", e);
        }
    }

    /**
     * Returns a Double at this path or the default value when missing.
     */
    public double getDouble(Object container, double defaultValue) {
        Double value = getDouble(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Double at this path using lenient conversion.
     */
    public Double getAsDouble(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asDouble(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Double", e);
        }
    }

    /**
     * Returns a Float at this path using strict conversion.
     */
    public Float getFloat(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toFloat(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Float", e);
        }
    }

    /**
     * Returns a Float at this path or the default value when missing.
     */
    public float getFloat(Object container, float defaultValue) {
        Float value = getFloat(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Float at this path using lenient conversion.
     */
    public Float getAsFloat(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asFloat(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Float", e);
        }
    }

    /**
     * Returns a BigInteger at this path using strict conversion.
     */
    public BigInteger getBigInteger(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toBigInteger(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "BigInteger", e);
        }
    }

    /**
     * Returns a BigInteger at this path or the default value when missing.
     */
    public BigInteger getBigInteger(Object container, BigInteger defaultValue) {
        BigInteger value = getBigInteger(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a BigInteger at this path using lenient conversion.
     */
    public BigInteger getAsBigInteger(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asBigInteger(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "BigInteger", e);
        }
    }

    /**
     * Returns a BigDecimal at this path using strict conversion.
     */
    public BigDecimal getBigDecimal(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toBigDecimal(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "BigDecimal", e);
        }
    }

    /**
     * Returns a BigDecimal at this path or the default value when missing.
     */
    public BigDecimal getBigDecimal(Object container, BigDecimal defaultValue) {
        BigDecimal value = getBigDecimal(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a BigDecimal at this path using lenient conversion.
     */
    public BigDecimal getAsBigDecimal(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asBigDecimal(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "BigDecimal", e);
        }
    }

    /**
     * Returns a Boolean at this path using strict conversion.
     */
    public Boolean getBoolean(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toBoolean(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Boolean", e);
        }
    }

    /**
     * Returns a Boolean at this path or the default value when missing.
     */
    public boolean getBoolean(Object container, boolean defaultValue) {
        Boolean value = getBoolean(container);
        return value == null ? defaultValue : value;
    }

    /**
     * Returns a Boolean at this path using lenient conversion.
     */
    public Boolean getAsBoolean(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.asBoolean(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, "Boolean", e);
        }
    }

    /**
     * Returns a JsonObject at this path using strict conversion.
     */
    public JsonObject getJsonObject(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toJsonObject(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "JsonObject", e);
        }
    }

    /**
     * Returns a Map at this path using strict conversion.
     */
    public Map<String, Object> getMap(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toMap(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Map<String,Object>", e);
        }
    }

    /**
     * Returns a typed Map at this path using strict conversion.
     */
    public <T> Map<String, T> getMap(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toMap(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Map<String," + clazz.getName() + ">", e);
        }
    }

    /**
     * Returns a JsonArray at this path using strict conversion.
     */
    public JsonArray getJsonArray(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toJsonArray(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "JsonArray", e);
        }
    }

    // List
    /**
     * Returns a List at this path using strict conversion.
     */
    public List<Object> getList(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toList(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "List<Object>", e);
        }
    }

    /**
     * Returns a typed List at this path using strict conversion.
     */
    public <T> List<T> getList(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toList(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "List<" + clazz.getName() + ">", e);
        }
    }

    /**
     * Returns an Object array at this path using strict conversion.
     */
    public Object[] getArray(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toArray(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Object[]", e);
        }
    }

    /**
     * Returns a typed array at this path using strict conversion.
     */
    public <T> T[] getArray(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toArray(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, clazz.getName() + "[]", e);
        }
    }

    /**
     * Returns a Set at this path using strict conversion.
     */
    public Set<Object> getSet(Object container) {
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toSet(value, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Set<Object>", e);
        }
    }

    /**
     * Returns a typed Set at this path using strict conversion.
     */
    public <T> Set<T> getSet(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.toSet(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, "Set<" + clazz.getName() + ">", e);
        }
    }

    /**
     * Returns a value at this path converted to the given type.
     */
    public <T> T get(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.to(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _strict(container, value, clazz.getName(), e);
        }
    }

    /**
     * Returns a value at this path converted to the inferred type parameter.
     *
     * @throws IllegalArgumentException if {@code reified} is nonempty
     * @throws NullPointerException if {@code reified} is null
     */
    @SuppressWarnings("unchecked")
    public <T> T get(Object container, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return get(container, clazz);
    }

    /**
     * Returns a value at this path using lenient conversion.
     */
    public <T> T getAs(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = getNode(container);
            return NodeMapper.as(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            throw _lenient(container, value, clazz.getName(), e);
        }
    }

    /**
     * Returns a value at this path using lenient conversion with inferred type.
     *
     * @throws IllegalArgumentException if {@code reified} is nonempty
     * @throws NullPointerException if {@code reified} is null
     */
    @SuppressWarnings("unchecked")
    public <T> T getAs(Object container, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return getAs(container, clazz);
    }

    /*
     * --------------------------------------------------------------
     * Find
     * --------------------------------------------------------------
     */

    /**
     * Finds and converts all matches using strict conversion.
     */
    public <T> List<T> find(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Asserts.notNull(container, "container");
        if (tail() instanceof PathSegment.Function) {
            throw new NodeException("function path '" + this + "' cannot be used with find()");
        }
        if (singleGet) {
            List<T> result = new ArrayList<>(1);
            Object value = _findOne(container, 1, segments.length, new NodeWalker.Access());
            if (value != NodeWalker.MISSING) result.add(NodeMapper.to(value, clazz, NodeConfig.DEFAULT));
            return result;
        }

        List<T> result = new ArrayList<>();
        _findAll(container, container, 1, segments.length, result,
                (n) -> NodeMapper.to(n, clazz, NodeConfig.DEFAULT), new TravAccess(), false);
        return result;
    }


    /**
     * Finds and converts all matches using strict conversion.
     */
    @SuppressWarnings("unchecked")
    public <T> List<T> find(Object container, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return find(container, clazz);
    }

    /**
     * Finds and converts all matches using lenient conversion.
     */
    public <T> List<T> findAs(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Asserts.notNull(container, "container");
        if (tail() instanceof PathSegment.Function) {
            throw new NodeException("function path '" + this + "' cannot be used with findAs()");
        }
        if (singleGet) {
            List<T> result = new ArrayList<>(1);
            Object value = _findOne(container, 1, segments.length, new NodeWalker.Access());
            if (value != NodeWalker.MISSING) result.add(NodeMapper.as(value, clazz, NodeConfig.DEFAULT));
            return result;
        }

        List<T> result = new ArrayList<>();
        _findAll(container, container, 1, segments.length, result,
                (n) -> NodeMapper.as(n, clazz, NodeConfig.DEFAULT), new TravAccess(), false);
        return result;
    }


    /*
     * --------------------------------------------------------------
     * Eval
     * --------------------------------------------------------------
     */

    /**
     * Evaluates the path and returns either a single value, a list of values,
     * or a function result. A multi-match path returns a list regardless of
     * its match count; an unresolved single-value path returns {@code null}.
     * <p>
     * When the last segment is a function token, the function is invoked with
     * the matched value(s) as target plus parsed literal arguments.
     */
    public Object _eval(Object container) {
        Asserts.notNull(container, "container");
        PathSegment ps = segments[segments.length - 1];
        if (singleGet) {
            Object value = _findOne(container, 1, segments.length, new NodeWalker.Access());
            return value == NodeWalker.MISSING ? null : value;
        }
        if (singleEval) {
            PathSegment.Function func = (PathSegment.Function) ps;
            NodeWalker.Access access = new NodeWalker.Access();
            boolean valueRaw = FunctionRegistry.usesValueRaw(func.name);
            Object value = valueRaw ? _findValueRaw(container, segments.length - 1, access)
                    : _findOne(container, 1, segments.length - 1, access);
            if (value == NodeWalker.MISSING) return null;
            return func.invoke(value, valueRaw ? access.kind : null);
        }

        List<Object> result = new ArrayList<>();
        _findAll(container, container, 1, segments.length, result,
                Function.identity(), new TravAccess(), false);
        if (result.isEmpty()) return ps instanceof PathSegment.Function ? null : result;

        if (ps instanceof PathSegment.Function) {
            PathSegment.Function func = (PathSegment.Function) ps;
            return func.invoke(result.size() == 1 ? result.get(0) : result, null);
        }
        return result;
    }

    /**
     * Evaluates the path and converts the result using strict conversion.
     * A single-element multi-match list is unwrapped when the requested target
     * is neither a collection, {@link JsonArray}, nor a Java array.
     */
    public <T> T eval(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = _eval(container);
            if (!singleGet
                    && !(tail() instanceof PathSegment.Function)
                    && value instanceof List && ((List<?>) value).size() == 1
                    && !Collection.class.isAssignableFrom(clazz)
                    && clazz != JsonArray.class && !clazz.isArray()) {
                value = ((List<?>) value).get(0);
            }
            return NodeMapper.to(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            if (e instanceof RegexRejectedException) throw (RegexRejectedException) e;
            String message = "cannot evaluate " + clazz.getName() + " from path '" + this + "': container=" +
                    Types.name(container) + ", value=" + Types.name(value);
            if (e instanceof BindingException) {
                BindingException binding = (BindingException) e;
                if (binding.hasPathSegment()) throw binding;
                if (value != null && _hasExactTargetPath()) {
                    throw new BindingException(message + ": " + binding.getMessage(), tail(), binding);
                }
                throw new BindingException(message + ": " + binding.getMessage(), binding);
            }
            throw new NodeException(message, e);
        }
    }

    /**
     * Evaluates the path and converts the result using strict conversion.
     * A single-element multi-match list is unwrapped when the requested target
     * is neither a collection, {@link JsonArray}, nor a Java array.
     */
    @SuppressWarnings("unchecked")
    public <T> T eval(Object container, T... reified) {
        if (reified.length > 0) throw new IllegalArgumentException("reified varargs must be empty");
        Class<T> clazz = (Class<T>) reified.getClass().getComponentType();
        return eval(container, clazz);
    }


    /**
     * Evaluates the path and converts the result using lenient conversion.
     * A single-element multi-match list is unwrapped when the requested target
     * is neither a collection, {@link JsonArray}, nor a Java array.
     */
    public <T> T evalAs(Object container, Class<T> clazz) {
        Asserts.notNull(clazz, "clazz");
        Object value = null;
        try {
            value = eval(container);
            if (!singleGet
                    && !(tail() instanceof PathSegment.Function)
                    && value instanceof List && ((List<?>) value).size() == 1
                    && !Collection.class.isAssignableFrom(clazz)
                    && clazz != JsonArray.class && !clazz.isArray()) {
                value = ((List<?>) value).get(0);
            }
            return NodeMapper.as(value, clazz, NodeConfig.DEFAULT);
        } catch (Exception e) {
            if (e instanceof RegexRejectedException) throw (RegexRejectedException) e;
            String message = "cannot coerce value at path '" + this + "' to " + clazz.getName() + ": container=" +
                    Types.name(container) + ", value=" + Types.name(value);
            if (e instanceof BindingException) {
                BindingException binding = (BindingException) e;
                if (binding.hasPathSegment()) throw binding;
                if (value != null && _hasExactTargetPath()) {
                    throw new BindingException(message + ": " + binding.getMessage(), tail(), binding);
                }
                throw new BindingException(message + ": " + binding.getMessage(), binding);
            }
            throw new NodeException(message, e);
        }
    }

    /*
     * --------------------------------------------------------------
     * Put
     * --------------------------------------------------------------
     */

    /**
     * Writes the value at the final path location and returns the previous value
     * when the target shape exposes one.
     * <p>
     * The parent container of the final segment must already exist; this method
     * mutates that parent and never replaces the root reference. Object-name
     * targets upsert {@link Map}/{@link JsonObject} members, including dynamic
      * JOJO members. Ordinary POJO targets require a settable declared property.
     * Array index targets write through
     * {@link org.sjf4j.Nodes#putInArray(Object, int, Object)}, which replaces existing
     * elements and appends when {@code idx == size}. Append targets write
     * through {@link org.sjf4j.Nodes#addInArray(Object, Object)}. POJO property writes
     * return {@code null} because they avoid reading the old value.
     *
     * @throws NodeException when the parent container does not exist or the last
     *                       segment cannot be written
     */
    public Object put(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if (lastContainer == NodeWalker.MISSING || Optionals.isNullOrEmpty(lastContainer)) {
            throw new NodeException("cannot put value at path '" + this + "': parent container does not exist");
        }
        return _putLast(lastContainer, segments[segments.length - 1], value, "put()", false);
    }

    /**
     * Writes the value only when the parent container of the final path segment
     * already exists.
     * <p>
     * Missing parents, Java null and empty Optional parents return {@code null}
     * without writing. Native JSON null at the final parent rejects writing.
     * Once the parent exists, the final write follows the same last-segment rules as
     * {@link #put(Object, Object)}, including its POJO property restrictions.
     *
     * @return the previous value when a write occurred and the target shape
     * exposes one, otherwise {@code null}
     */
    public Object putIfParentPresent(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if (lastContainer == NodeWalker.MISSING) return null;
        return _putLast(lastContainer, segments[segments.length - 1], value, "putIfParentPresent()", true);
    }

    /**
     * Ensures intermediate containers exist and writes the value at the final
     * path location.
     * <p>
     * This mutates existing addressed containers and any containers it creates.
     * Auto-creation is only supported for single paths made of root/name/index/
     * append segments. Missing containers are created based on inferred static
     * type. Only Java null and empty Optional slots are materialized; native JSON null
     * nodes are existing scalar nodes and cannot be traversed for writing.
     * Intermediate array indexes use {@link org.sjf4j.Nodes#putInArray(Object, int, Object)}
     * semantics when a missing container is written back: existing indexes are
     * replaced and {@code index == size} appends for appendable arrays.
     * Once the parent container exists, the final write follows the same last-
     * segment rules as {@link #put(Object, Object)}, including its POJO property
     * restrictions.
     */
    public Object ensurePut(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _ensureContainersInPath(container);
        PathSegment last = segments[segments.length - 1];
        if (last instanceof PathSegment.Append && this instanceof JsonPointer
                && Optionals.unwrapAll(lastContainer) instanceof Set) {
            throw new NodeException("JSON Pointer cannot append to Set");
        }
        return _putLast(lastContainer, last, value, "ensurePut()", false);
    }

    /**
     * Ensures the final path location exists, and writes only when the current
     * value is absent, Java {@code null}, or an empty Optional. Native JSON null
     * nodes are existing values.
     * <p>
     * Missing parent containers are created using {@link #ensurePut(Object, Object)}.
     * For object-name and pointer-object-key targets, absent means the key is
     * missing or currently maps to Java {@code null} or an empty Optional; an unknown ordinary POJO property
     * fails rather than becoming a new member. For array-index targets, indexes
     * are normalized first; indexes greater than the current size fail, indexes
     * equal to the current size append, and existing indexes are replaced only
     * when their current value is Java {@code null} or an empty Optional. Append targets always append.
     *
     * @return {@code null} when a write happened at an absent/null location, or
     * the existing non-null value when no write was performed
     */
    public Object ensurePutIfAbsent(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if (lastContainer == NodeWalker.MISSING || Optionals.isNullOrEmpty(lastContainer)) {
            return ensurePut(container, value);
        }

        PathSegment lastPs = segments[segments.length - 1];
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            Object current = NodeWalker.getInObject(lastContainer, name);
            if (Optionals.isNullOrEmpty(current)) {
                NodeWalker.putInObject(lastContainer, name, value);
                return null;
            }
            return current;
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                Object current = NodeWalker.getInObject(lastContainer, index.pointerRaw);
                if (Optionals.isNullOrEmpty(current)) {
                    NodeWalker.putInObject(lastContainer, index.pointerRaw, value);
                    return null;
                }
                return current;
            }
            int size = NodeWalker.sizeInArray(lastContainer);
            int idx = index.index < 0 ? size + index.index : index.index;
            if (idx < 0 || idx > size) {
                throw new NodeException("cannot ensure-put-if-absent value at indexed path '" + this +
                        "': index " + index.index + " is out of bounds for array size " + size);
            }
            if (idx == size) {
                return NodeWalker.putInArray(lastContainer, idx, value);
            }
            Object current = NodeWalker.getInArray(lastContainer, idx);
            if (Optionals.isNullOrEmpty(current)) {
                NodeWalker.putInArray(lastContainer, idx, value);
                return null;
            }
            return current;
        } else if (lastPs instanceof PathSegment.Append) {
            if (((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
                Object current = NodeWalker.getInObject(lastContainer, "-");
                if (Optionals.isNullOrEmpty(current)) {
                    NodeWalker.putInObject(lastContainer, "-", value);
                    return null;
                }
                return current;
            }
            NodeWalker.addInArray(lastContainer, value);
            return null;
        } else {
            throw new NodeException("unsupported last path token '" + lastPs +
                    "'; ensurePutIfAbsent() expected Name, Index, or Append token");
        }
    }

    /**
     * Recomputes and writes every matched target location with access to the
     * matched parent container and current value.
     * <p>
     * Only already-matched parent containers are updated; JSON null parents are skipped.
     *
     * <p>The first callback argument is the matched parent container of the last
     * path segment. The second is the current value at that location, or
     * {@code null} for append targets.
     *
     * @return number of matched locations written
     */
    public int compute(Object container, BiFunction<Object, Object, Object> computer) {
        Asserts.notNull(container, "container");
        Asserts.notNull(computer, "computer");
        PathSegment lastPs = segments[segments.length - 1];
        if (!(lastPs instanceof PathSegment.Name || lastPs instanceof PathSegment.Index
                || lastPs instanceof PathSegment.Append)) {
            throw new NodeException("unsupported last path token '" + lastPs +
                    "'; compute() expected Name, Index, or Append token");
        }
        if (singlePut) {
            Object parent = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
            if (parent == NodeWalker.MISSING || JsonType.of(parent).isNull()) return 0;
            _computeLast(parent, lastPs, computer);
            return 1;
        }

        ArrayList<Object> parents = new ArrayList<>();
        _findAll(container, container, 1, segments.length - 1, parents,
                Function.identity(), new TravAccess(), false);

        int count = 0;
        for (int i = 0, len = parents.size(); i < len; i++) {
            Object parent = parents.get(i);
            if (JsonType.of(parent).isNull()) continue;
            _computeLast(parent, lastPs, computer);
            count++;
        }
        return count;
    }

    /*
     * --------------------------------------------------------------
     * Has
     * --------------------------------------------------------------
     */

    /**
     * Returns true when the node exists and its JSON-semantic value is non-null.
     */
    public boolean hasNonNull(Object container) {
        Object value = getNode(container);
        return value != null && !JsonType.of(value).isNull();
    }

    /**
     * Returns whether the addressed location exists, including a stored null.
     * Uses the same traversal semantics as {@link #getNode(Object)}.
     * Append-only positions are not readable locations. Getters may be invoked.
     */
    public boolean contains(Object container) {
        Asserts.notNull(container, "container");
        PathSegment last = tail();
        if (last instanceof PathSegment.Append && ((PathSegment.Append) last).pointerRaw == null) {
            return false;
        }
        return _findOne(container, 1, segments.length, new NodeWalker.Access()) != NodeWalker.MISSING;
    }

    /*
     * --------------------------------------------------------------
     * JSON Patch: Add, Replace, Remove
     * --------------------------------------------------------------
     */

    /**
     * Applies JSON Patch {@code add} semantics at this pointer path.
     * <p>
     * This mutates the addressed parent; it cannot replace a root reference.
     * Name targets upsert {@link Map}/{@link JsonObject} members, including
      * dynamic JOJO members; ordinary POJOs require a settable declared property.
     * Index targets insert into lists and
     * {@link JsonArray}; append targets ({@code -}) append to appendable arrays.
     * Java arrays and sets reject indexed insertion.
     */
    public void add(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if  (lastContainer == NodeWalker.MISSING || JsonType.of(lastContainer).isNull())
            throw new NodeException("cannot add value at path '" + this + "': parent container does not exist");

        PathSegment lastPs = segments[segments.length - 1];
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            NodeWalker.putInObject(lastContainer, name, value);
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                NodeWalker.putInObject(lastContainer, index.pointerRaw, value);
            } else {
                NodeWalker.addInArray(lastContainer, index.index, value);
            }
        } else if (lastPs instanceof PathSegment.Append) {
            if (((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
                NodeWalker.putInObject(lastContainer, "-", value);
            } else {
                if (Optionals.unwrapAll(lastContainer) instanceof Set) {
                    throw new NodeException("JSON Patch cannot append to Set");
                }
                NodeWalker.addInArray(lastContainer, value);
            }
        } else {
            throw new NodeException("unsupported last path token '" + lastPs +
                    "'; add() expected Name, Index, or Append token");
        }
    }

    /**
     * Applies JSON Patch {@code replace} semantics (target must already exist).
     * <p>
     * This mutates the addressed parent. POJO replacement requires an existing
      * settable declared property; Java arrays allow only in-range replacement.
     *
     * @return previous value at the replaced location
     */
    public Object replace(Object container, Object value) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if  (lastContainer == NodeWalker.MISSING || JsonType.of(lastContainer).isNull()) {
            throw new NodeException("cannot replace value at path '" + this + "': parent container does not exist");
        }
        PathSegment lastPs = segments[segments.length - 1];
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            if (!NodeWalker.containsInObject(lastContainer, name)) {
                throw new NodeException("cannot replace value at non-existent path '" + this + "'");
            }
            return NodeWalker.putInObject(lastContainer, name, value);
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                if (!NodeWalker.containsInObject(lastContainer, index.pointerRaw)) {
                    throw new NodeException("cannot replace value at non-existent path '" + this + "'");
                }
                return NodeWalker.putInObject(lastContainer, index.pointerRaw, value);
            }
            if (!NodeWalker.containsInArray(lastContainer, index.index)) {
                throw new NodeException("cannot replace value at non-existent path '" + this + "'");
            }
            return NodeWalker.setInArray(lastContainer, index.index, value);
        } else if (lastPs instanceof PathSegment.Append && ((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
            if (!NodeWalker.containsInObject(lastContainer, "-")) {
                throw new NodeException("cannot replace value at non-existent path '" + this + "'");
            }
            return NodeWalker.putInObject(lastContainer, "-", value);
        } else {
            throw new NodeException("unsupported last path token '" + lastPs +
                    "'; replace() expected Name or Index token");
        }
    }

    /**
     * Removes the value at this path when the target exists.
     * <p>
     * Missing parent paths return {@code null}. Missing object keys return
     * {@code null} only for removable object members such as {@link Map},
     * {@link JsonObject}, and dynamic JOJO members. Ordinary POJO properties,
     * including unknown keys, cannot be removed and may fail. Array removals
     * still follow array index rules and may fail for out-of-range indexes.
     * Java-array elements cannot be removed.
     *
     * @return removed value, or {@code null} when no value was removed
     */
    public Object removeIfPresent(Object container) {
        Asserts.notNull(container, "container");
        Object lastContainer = _findOne(container, 1, segments.length - 1, new NodeWalker.Access());
        if  (lastContainer == NodeWalker.MISSING || JsonType.of(lastContainer).isNull()) return null;

        PathSegment lastPs = segments[segments.length - 1];
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            return NodeWalker.removeInObject(lastContainer, name);
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                return NodeWalker.removeInObject(lastContainer, index.pointerRaw);
            }
            return NodeWalker.removeInArray(lastContainer, index.index);
        } else if (lastPs instanceof PathSegment.Append && ((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
            return NodeWalker.removeInObject(lastContainer, "-");
        } else {
            throw new NodeException("unsupported last path segment '" + lastPs +
                    "'; remove() expected Name or Index segment");
        }
    }


    /*
     * --------------------------------------------------------------
     * Private Helpers
     * --------------------------------------------------------------
     */

    /** Resolves a numeric Pointer token; external owners reuse the resolved adapter and shape. */
    private static void _accessPointerIndex(Object node, PathSegment.Index index, NodeWalker.Access acc) {
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node instanceof Map || node instanceof JsonObject) {
            NodeWalker.tryAccessForGetInObject(node, index.pointerRaw, acc);
            return;
        }
        if (node instanceof List || node instanceof JsonArray || node != null && node.getClass().isArray()) {
            NodeWalker.tryAccessForGetInArray(node, index.index, acc);
            return;
        }

        acc.node = null;
        acc.present = false;
        if (node == null || node instanceof Set) return;
        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = ti.externalNode.nodeKind(node).jsonType();
            if (shape.isObject()) {
                acc.node = ti.externalNode.getInObject(node, index.pointerRaw);
                acc.present = acc.node != null || ti.externalNode.containsInObject(node, index.pointerRaw);
            } else if (shape.isArray()) {
                acc.node = ti.externalNode.getInArray(node, index.index);
                if (acc.node != null) {
                    acc.present = true;
                } else {
                    int size = ti.externalNode.sizeInArray(node);
                    acc.present = index.index >= -size && index.index < size;
                }
            }
        } else if (ti.pojoInfo != null) {
            PropertyInfo property = ti.pojoInfo.getPropertyNoAlias(index.pointerRaw);
            if (property != null && property.gettable) {
                acc.node = property.invokeGetter(node);
                acc.present = true;
            }
        }
    }

    /**
     * Finds a single match for the path (optionally stopping before the tail).
     * <p>
     * Missing locations return the shared {@link NodeWalker#MISSING} sentinel, while
     * existing locations whose value is {@code null} return {@code null}. Public
     * APIs that collapse missing and null (for example {@link #getNode(Object)})
     * translate {@code NodeWalker.MISSING} back to {@code null}; query APIs such as
     * {@link #find(Object, Class)} use the sentinel to omit missing locations while
     * preserving present-null matches.
     */
    Object _findOne(Object container, int startIdx, int endExclusive, NodeWalker.Access acc) {
        NodeKind.requireObnt(container);
        Object node = container;
        for (int i = startIdx; i < endExclusive; i++) {
            if (node == null) return NodeWalker.MISSING;
            PathSegment ps = segments[i];
            if (ps instanceof PathSegment.Name) {
                NodeWalker.tryAccessForGetInObject(node, ((PathSegment.Name) ps).name, acc);
                if (!acc.present) return NodeWalker.MISSING;
                node = acc.node;
            } else if (ps instanceof PathSegment.Index) {
                PathSegment.Index index = (PathSegment.Index) ps;
                if (index.pointerRaw == null) {
                    NodeWalker.tryAccessForGetInArray(node, index.index, acc);
                } else {
                    _accessPointerIndex(node, index, acc);
                }
                if (!acc.present) return NodeWalker.MISSING;
                node = acc.node;
            } else if (ps instanceof PathSegment.Append
                    && ((PathSegment.Append) ps).pointerRaw != null) {
                // On objects, "-" is a member name; on arrays it is not a readable element.
                NodeWalker.tryAccessForGetInObject(node, "-", acc);
                if (!acc.present) return NodeWalker.MISSING;
                node = acc.node;
            } else if (ps instanceof PathSegment.Descendant) {
                if (i + 1 >= segments.length) throw new NodeException("descendant '..' cannot appear at the end");
                List<Object> result = new ArrayList<>();
                _findMatch(container, node, i + 1, endExclusive, result, Function.identity(),
                        acc instanceof TravAccess ? ((TravAccess) acc).child() : new TravAccess());
                if (result.isEmpty()) {
                    return NodeWalker.MISSING;
                } else if (result.size() == 1) {
                    return result.get(0);
                } else {
                    throw new NodeException("path '" + this + "' matched " + result.size() +
                            " results, but this method requires a single value");
                }
            } else if (ps instanceof PathSegment.Param) {
                throw new NodeException("path parameter " + ps +
                        " can only be used in @GetByPath-style annotations");
            } else {
                throw new NodeException("unsupported path segment '" + ps + "'");
            }
        }
        return node;
    }

    /** Converts only the terminal selection of a singular value expression to ValueRaw. */
    Object _findValueRaw(Object container, int end, NodeWalker.Access access) {
        NodeKind.requireObnt(container);
        if (end <= 1) {
            return container == NodeWalker.MISSING ? access.missingValueRaw()
                    : NodeMapper.toValueRaw(container, null, access, NodeConfig.DEFAULT);
        }
        Object owner = _findOne(container, 1, end - 1, access);
        if (owner == NodeWalker.MISSING || owner == null) {
            return access.missingValueRaw();
        }
        PathSegment tail = segments[end - 1];
        if (tail instanceof PathSegment.Name) {
            NodeWalker.tryAccessForValueRawInObject(owner, ((PathSegment.Name) tail).name, access, NodeConfig.DEFAULT);
            return access.present ? access.node : NodeWalker.MISSING;
        }
        if (tail instanceof PathSegment.Index && ((PathSegment.Index) tail).pointerRaw == null) {
            NodeWalker.tryAccessForGetInArray(owner, ((PathSegment.Index) tail).index, access);
            return access.present ? NodeMapper.toValueRaw(access.node, null, access, NodeConfig.DEFAULT)
                    : access.missingValueRaw();
        }
        Object value = _findOne(owner, end - 1, end, access);
        return value == NodeWalker.MISSING ? access.missingValueRaw()
                : NodeMapper.toValueRaw(value, null, access, NodeConfig.DEFAULT);
    }

    /**
     * Collects matches through the remaining segments. When {@code nested}
     * is true, the caller's binding must survive this evaluation: direct
     * reads reuse its result fields, while a new binding uses its child frame.
     */
    private <T> void _findAll(Object root, Object current, int startIdx, int endExclusive,
                              List<T> result, Function<Object, T> converter, TravAccess acc, boolean nested) {
        NodeKind.requireObnt(current);
        Object node = current;
        for (int i = startIdx; i < endExclusive; i++) {
            if (node == null) return;
            PathSegment ps = segments[i];
            if (i == endExclusive - 1 && endExclusive == segments.length && ps instanceof PathSegment.Function) break;
            if (ps instanceof PathSegment.Name) {
                NodeWalker.tryAccessForGetInObject(node, ((PathSegment.Name) ps).name, acc);
                if (!acc.present) return;
                node = acc.node;
                continue;
            }
            if (ps instanceof PathSegment.Index) {
                PathSegment.Index index = (PathSegment.Index) ps;
                if (index.pointerRaw == null) {
                    NodeWalker.tryAccessForGetInArray(node, index.index, acc);
                } else {
                    _accessPointerIndex(node, index, acc);
                }
                if (!acc.present) return;
                node = acc.node;
                continue;
            }
            if (ps instanceof PathSegment.Append && ((PathSegment.Append) ps).pointerRaw != null) {
                NodeWalker.tryAccessForGetInObject(node, "-", acc);
                if (!acc.present) return;
                node = acc.node;
                continue;
            }
            final int nextI = i + 1;
            TravAccess trav = nested ? acc.child() : acc;
            if (ps instanceof PathSegment.Descendant) {
                if (i + 1 >= segments.length) throw new NodeException("descendant '..' cannot appear at the end");
                _findMatch(root, node, nextI, endExclusive, result, converter, trav);
                return;
            }
            JsonType jt = trav.bind(node);
            if (ps instanceof PathSegment.Wildcard) {
                if (jt.isObject()) {
                    trav.forEachObject(
                            (k, v) -> _findAll(root, v, nextI, endExclusive, result, converter, trav, true));
                } else if (jt.isArray()) {
                    trav.forEachArray(
                            (j, v) -> _findAll(root, v, nextI, endExclusive, result, converter, trav, true));
                }
            } else if (ps instanceof PathSegment.Filter) {
                PathSegment.Filter filter = (PathSegment.Filter) ps;
                if (jt.isArray()) {
                    trav.forEachArray((j, v) -> {
                        if (filter.filterExpr.evalTruth(root, v, trav)) {
                            _findAll(root, v, nextI, endExclusive, result, converter, trav, true);
                        }
                    });
                } else if (jt.isObject()) {
                    trav.forEachObject((k, v) -> {
                        if (filter.filterExpr.evalTruth(root, v, trav)) {
                            _findAll(root, v, nextI, endExclusive, result, converter, trav, true);
                        }
                    });
                } else if (filter.filterExpr.evalTruth(root, node, trav)) {
                    continue;
                }
            } else if (ps instanceof PathSegment.Slice) {
                if (jt.isArray() && trav.isIndexed()) {
                    int size = trav.sizeInArray();
                    _findSlice(root, (PathSegment.Slice) ps, size, nextI, endExclusive, result, converter, trav);
                }
            } else if (ps instanceof PathSegment.Union) {
                _findUnion(root, jt, (PathSegment.Union) ps, nextI, endExclusive, result, converter, trav);
            } else {
                throw new NodeException("unexpected path segment '" + ps + "'");
            }
            return;
        }
        result.add(converter.apply(node));
    }

    /**
     * Matches the next selector against each descendant container, visiting
     * its selected children before descending further in iteration order.
     */
    <T> void _findMatch(Object root, Object current, int startIdx, int endExclusive,
                                 List<T> result, Function<Object, T> converter, TravAccess acc) {
        if (current == null) return;
        PathSegment ps = segments[startIdx];
        if (ps instanceof PathSegment.Name) {
            _findMatchName(current, new NameMatch<>(root, ((PathSegment.Name) ps).name,
                    startIdx, endExclusive, result, converter), acc);
            return;
        }
        JsonType jt = acc.bind(current);
        if (ps instanceof PathSegment.Slice && jt.isArray()) {
            if (acc.isIndexed()) {
                int size = acc.sizeInArray();
                _findSlice(root, (PathSegment.Slice) ps, size, startIdx + 1, endExclusive, result, converter, acc);
            }
            acc.forEachArray((j, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
            return;
        }
        if (ps instanceof PathSegment.Union && (jt.isObject() || jt.isArray())) {
            _findUnion(root, jt, (PathSegment.Union) ps,
                    startIdx + 1, endExclusive, result, converter, acc);
            if (jt.isObject()) {
                acc.forEachObject((k, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
            } else {
                acc.forEachArray((j, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
            }
            return;
        }
        if (ps instanceof PathSegment.Index && jt.isArray()) {
            if (acc.isIndexed()) {
                acc.accessInArray(((PathSegment.Index) ps).index);
                if (acc.present) {
                    if (startIdx >= endExclusive) result.add(converter.apply(current));
                    else _findAll(root, acc.node, startIdx + 1, endExclusive, result, converter, acc, true);
                }
            }
            acc.forEachArray((j, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
            return;
        }
        if (ps instanceof PathSegment.Filter) {
            PathSegment.Filter filter = (PathSegment.Filter) ps;
            if (jt.isObject()) {
                acc.forEachObject((k, v) -> {
                    if (filter.filterExpr.evalTruth(root, v, acc)) {
                        _findAll(root, v, startIdx + 1, endExclusive, result, converter, acc, true);
                    }
                });
                acc.forEachObject((k, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
                return;
            }
            if (jt.isArray()) {
                acc.forEachArray((j, v) -> {
                    if (filter.filterExpr.evalTruth(root, v, acc)) {
                        _findAll(root, v, startIdx + 1, endExclusive, result, converter, acc, true);
                    }
                });
                acc.forEachArray((j, v) -> _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child()));
                return;
            }
        }
        if (jt.isObject()) {
            acc.forEachObject((k, v) -> {
                if (ps.matchKey(k)) {
                    if (startIdx >= endExclusive) {
                        result.add(converter.apply(current));
                    } else {
                        _findAll(root, v, startIdx + 1, endExclusive, result, converter, acc, true);
                    }
                }
            });
            acc.forEachObject((k, v) -> {
                _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child());
            });
        } else if (jt.isArray()) {
            int size = acc.sizeInArray();
            acc.forEachArray((j, v) -> {
                if (ps.matchIndex(j, size)) {
                    if (startIdx >= endExclusive) {
                        result.add(converter.apply(current));
                    } else {
                        _findAll(root, v, startIdx + 1, endExclusive, result, converter, acc, true);
                    }
                }
            });
            acc.forEachArray((j, v) -> {
                _findMatch(root, v, startIdx, endExclusive, result, converter, acc.child());
            });
        }
    }

    /**
     * Matches descendant members by name. Map and List containers retain
     * local references and need no binding; other containers use a bound
     * frame and the reusable visitor.
     */
    private <T> void _findMatchName(Object current, NameMatch<T> match, TravAccess acc) {
        Object node = current;
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node == null || node instanceof Number || node instanceof String || node instanceof Boolean) {
            return;
        }

        if (node instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) node;
            Object value = map.get(match.name);
            if (value != null || map.containsKey(match.name)) {
                if (match.startIdx >= match.endExclusive) {
                    match.result.add(match.converter.apply(current));
                } else {
                    _findAll(match.root, value, match.startIdx + 1, match.endExclusive,
                            match.result, match.converter, acc, false);
                }
            }
            for (Object child : map.values()) {
                _findMatchName(child, match, acc);
            }
            return;
        }
        if (node instanceof List) {
            List<?> list = (List<?>) node;
            if (list instanceof RandomAccess) {
                for (int i = 0, size = list.size(); i < size; i++) {
                    _findMatchName(list.get(i), match, acc);
                }
            } else {
                for (Object child : list) {
                    _findMatchName(child, match, acc);
                }
            }
            return;
        }

        JsonType jt = acc.bind(node);
        if (jt.isObject()) {
            acc.accessInObject(match.name);
            if (acc.present) {
                if (match.startIdx >= match.endExclusive) {
                    match.result.add(match.converter.apply(current));
                } else {
                    _findAll(match.root, acc.node, match.startIdx + 1, match.endExclusive,
                            match.result, match.converter, acc, true);
                }
            }
        } else if (!jt.isArray()) {
            return;
        }
        TravAccess previous = match.frame;
        match.frame = acc;
        try {
            if (jt.isObject()) acc.forEachObject(match);
            else acc.forEachArray(match);
        } finally {
            match.frame = previous;
        }
    }

    /**
     * Recursive name visitor scoped to one descendant scan. Both object
     * and array iteration share it; the active frame is restored after
     * each recursive visit.
     */
    private final class NameMatch<T> implements BiConsumer<String, Object>, IdxConsumer<Object> {
        private final Object root;
        private final String name;
        private final int startIdx;
        private final int endExclusive;
        private final List<T> result;
        private final Function<Object, T> converter;
        private TravAccess frame;

        private NameMatch(Object root, String name, int startIdx, int endExclusive,
                          List<T> result, Function<Object, T> converter) {
            this.root = root;
            this.name = name;
            this.startIdx = startIdx;
            this.endExclusive = endExclusive;
            this.result = result;
            this.converter = converter;
        }

        @Override
        public void accept(String key, Object value) {
            _findMatchName(value, this, frame.child());
        }

        @Override
        public void accept(int index, Object value) {
            _findMatchName(value, this, frame.child());
        }
    }

    /**
     * Evaluates union members in selector order against the bound container,
     * retaining duplicate matches and continuing the remaining path.
     */
    private <T> void _findUnion(Object root, JsonType shape,
                                PathSegment.Union union, int nextIdx, int endExclusive,
                                List<T> result, Function<Object, T> converter, TravAccess acc) {
        if (shape.isObject()) {
            for (PathSegment member : union.union) {
                if (member instanceof PathSegment.Name) {
                    acc.accessInObject(((PathSegment.Name) member).name);
                    if (acc.present) _findAll(root, acc.node, nextIdx, endExclusive, result, converter, acc, true);
                }
            }
        } else if (shape.isArray() && acc.isIndexed()) {
            int size = acc.sizeInArray();
            for (PathSegment member : union.union) {
                if (member instanceof PathSegment.Index) {
                    int index = ((PathSegment.Index) member).index;
                    if (index < 0) index += size;
                    if (index >= 0 && index < size) {
                        _findAll(root, acc.getInArray(index), nextIdx, endExclusive, result, converter, acc, true);
                    }
                } else if (member instanceof PathSegment.Slice) {
                    _findSlice(root, (PathSegment.Slice) member, size, nextIdx, endExclusive, result, converter, acc);
                }
            }
        }
    }

    /**
     * Selects elements from the bound array in slice order and evaluates the
     * remaining path for each selected element. Shared by direct, descendant
     * and union slice selectors; normalizes omitted and negative bounds and
     * clamps them to the array size for either direction of traversal.
     */
    private <T> void _findSlice(Object root, PathSegment.Slice slice, int size, int nextIdx, int endExclusive,
                                 List<T> result, Function<Object, T> converter, TravAccess acc) {
        long step = slice.step == null ? 1 : slice.step;
        long first = slice.start == null ? (step < 0 ? size - 1L : 0L) : slice.start;
        long last = slice.end == null ? (step < 0 ? -1L : size) : slice.end;
        if (slice.start != null && first < 0) first += size;
        if (slice.end != null && last < 0) last += size;
        if (step < 0) {
            first = Math.min(Math.max(first, -1L), size - 1L);
            last = Math.min(Math.max(last, -1L), size - 1L);
            for (long j = first; j > last; j += step) {
                _findAll(root, acc.getInArray((int) j), nextIdx, endExclusive, result, converter, acc, true);
            }
        } else {
            first = Math.min(Math.max(first, 0L), size);
            last = Math.min(Math.max(last, 0L), size);
            for (long j = first; j < last; j += step) {
                _findAll(root, acc.getInArray((int) j), nextIdx, endExclusive, result, converter, acc, true);
            }
        }
    }

    private Object _putLast(Object lastContainer, PathSegment lastPs, Object value, String opName, boolean ifParentPresent) {
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            return ifParentPresent ? NodeWalker.putInObjectIfParentPresent(lastContainer, name, value)
                    : NodeWalker.putInObject(lastContainer, name, value);
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                return ifParentPresent ? NodeWalker.putInObjectIfParentPresent(lastContainer, index.pointerRaw, value)
                        : NodeWalker.putInObject(lastContainer, index.pointerRaw, value);
            }
            return ifParentPresent ? NodeWalker.putInArrayIfParentPresent(lastContainer, index.index, value)
                    : NodeWalker.putInArray(lastContainer, index.index, value);
        } else if (lastPs instanceof PathSegment.Append) {
            if (((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
                return ifParentPresent ? NodeWalker.putInObjectIfParentPresent(lastContainer, "-", value)
                        : NodeWalker.putInObject(lastContainer, "-", value);
            }
            if (ifParentPresent) NodeWalker.addInArrayIfParentPresent(lastContainer, value);
            else NodeWalker.addInArray(lastContainer, value);
            return null;
        } else {
            if (ifParentPresent && Optionals.isNullOrEmpty(lastContainer)) return null;
            throw new NodeException("unsupported last path segment '" + lastPs +
                    "'; " + opName + " expected Name, Index, or Append segment");
        }
    }


    private void _computeLast(Object lastContainer, PathSegment lastPs, BiFunction<Object, Object, Object> computer) {
        if (lastPs instanceof PathSegment.Name) {
            String name = ((PathSegment.Name) lastPs).name;
            Object current = NodeWalker.getInObject(lastContainer, name);
            NodeWalker.putInObject(lastContainer, name, computer.apply(lastContainer, current));
        } else if (lastPs instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) lastPs;
            if (index.isObjectKey(lastContainer)) {
                Object current = NodeWalker.getInObject(lastContainer, index.pointerRaw);
                NodeWalker.putInObject(lastContainer, index.pointerRaw, computer.apply(lastContainer, current));
            } else {
                Object current = NodeWalker.getInArray(lastContainer, index.index);
                NodeWalker.putInArray(lastContainer, index.index, computer.apply(lastContainer, current));
            }
        } else if (lastPs instanceof PathSegment.Append) {
            if (((PathSegment.Append) lastPs).isObjectKey(lastContainer)) {
                Object current = NodeWalker.getInObject(lastContainer, "-");
                NodeWalker.putInObject(lastContainer, "-", computer.apply(lastContainer, current));
            } else {
                NodeWalker.addInArray(lastContainer, computer.apply(lastContainer, null));
            }
        } else {
            throw new NodeException("unsupported last path segment '" + lastPs +
                    "'; compute() expected Name, Index, or Append segment");
        }
    }

    /**
     * Ensures intermediate containers exist for single-path traversal and
     * returns the parent container of the final segment.
     */
    private Object _ensureContainersInPath(Object container) {
        if (!isSinglePut()) {
            throw new NodeException("JsonPath '" + this + "' must represent a single-node path; " +
                    "automatic container creation supports only Root, Name, Index, and Append segments");
        }
        NodeWalker.Access access = new NodeWalker.Access();
        Object owner = container;
        Type type = container.getClass();
        boolean pointerPath = this instanceof JsonPointer || (raw != null && raw.startsWith("/"));
        for (int i = 1, len = segments.length - 1; i < len; i++) {
            PathSegment ps = segments[i];
            PathSegment next = segments[i + 1];
            boolean nextObject = next instanceof PathSegment.Name
                    && (!pointerPath || !"-".equals(((PathSegment.Name) next).name));
            boolean appendName = pointerPath && ps instanceof PathSegment.Name
                    && "-".equals(((PathSegment.Name) ps).name) && JsonType.of(owner).isArray();
            if (type == Object.class) type = owner.getClass();
            String key = null;
            Integer index = null;
            boolean append = ps instanceof PathSegment.Append || appendName;
            if (ps instanceof PathSegment.Name && !appendName) {
                key = ((PathSegment.Name) ps).name;
                NodeWalker.accessForPutInObject(owner, type, key, access);
            } else if (ps instanceof PathSegment.Index) {
                PathSegment.Index idx = (PathSegment.Index) ps;
                if (idx.isObjectKey(owner)) {
                    key = idx.pointerRaw;
                    NodeWalker.accessForPutInObject(owner, type, key, access);
                } else {
                    index = idx.index;
                    NodeWalker.accessForPutInArray(owner, type, index, access);
                }
            } else if (append) {
                if (pointerPath && Optionals.unwrapAll(owner) instanceof Set) {
                    throw new NodeException("JSON Pointer cannot append to Set");
                }
                NodeWalker.accessForPutInArray(owner, type, null, access);
            } else {
                throw new NodeException("unexpected path segment '" + ps + "'");
            }
            Object child = access.node;
            if (Optionals.isNullOrEmpty(child)) {
                if (!access.puttable) throw new NodeException("cannot create intermediate at '" + ps + "'");
                child = nextObject ? NodeWalker.createObjectNode(access.type) : NodeWalker.createArrayNode(access.type);
                if (pointerPath && (next instanceof PathSegment.Append
                        || next instanceof PathSegment.Name && "-".equals(((PathSegment.Name) next).name))
                        && Optionals.unwrapAll(child) instanceof Set) {
                    throw new NodeException("JSON Pointer cannot append to Set");
                }
                if (append) NodeWalker.addInArray(owner, child);
                else if (index != null) NodeWalker.putInArray(owner, index, child);
                else NodeWalker.putInObject(owner, key, child);
            }
            owner = child;
            type = access.type;
        }
        return owner;
    }

}
