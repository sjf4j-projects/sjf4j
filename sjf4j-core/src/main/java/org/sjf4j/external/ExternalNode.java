package org.sjf4j.external;

import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.NodeConfig;
import org.sjf4j.Nodes;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/**
 * Optional adapter for an external OBNT node representation.
 *
 * <p>{@code N} is the adapted node type; {@code C} is the common type of
 * direct children. A homogeneous AST uses the same type for both, a
 * heterogeneous container may use {@code Object} for children. C also defines
 * the type used when automatically creating missing children; a
 * scalar-only adapter uses {@code Object} for its unused child type.
 * An adapter need not support every JSON shape. Within one discovery scope,
 * adapter root types must not overlap: a node type may match only one adapter.
 * Native OBNT representations retain their usual JSON classification.
 *
 * <p>Node arguments are non-null. Structural reads preserve the original
 * representation: a present JSON null may be Java {@code null} or a native
 * node classified as {@link JsonType#NULL}. Presence is independent of the
 * returned value. A native JSON null is an existing scalar for structural writes:
 * Ensure does not replace it, and it is not a writable parent. JSON value
 * classification, conversion and encoding still treat it as null.
 * Adapters that classify native JSON null must implement all
 * three strict scalar extraction methods to return Java {@code null} for it.
 * Value factories never receive JSON null during mapping.
 * Invalid shapes and external write values throw {@link NodeException}.
 *
 * <p>Strict conversions accept only their matching scalar type or JSON null.
 * Lenient number and boolean conversions follow {@link Nodes#asNumber(Object)}
 * and {@link Nodes#asBoolean(Object)}. Objects and arrays cannot be converted
 * to numbers or booleans.</p>
 *
 * <p>Adapters may provide traversal and mutation operations. When they provide
 * object key or entry sets, those sets are backing views. Mutable views
 * support removal and validate entry writes; immutable views reject mutation.
 * Array indexes normalize negative values with {@code size + index};
 * invalid gets return {@code null}, while invalid set/remove and indexed add
 * throw. Indexed add accepts normalized indexes from {@code 0} through
 * {@code size}. Presence is determined by key membership or normalized array bounds.</p>
 *
 * <p>Supported mutations store Java {@code null} using the container's JSON
 * null representation; they must not remove the member or element instead.
 * An adapter that supports {@link #copy(Object)} should shallow-copy only
 * the outer container and share its children. The default {@code copy} returns scalar nodes unchanged and
 * rejects object, array, and unknown shapes. Factories
 * create native object or array containers for the adapter root or its
 * corresponding concrete shape. Only type declarations and classification
 * are mandatory; unsupported operations fail fast by default, except where
 * a method specifies another
 * default.</p>
 *
 * @param <N> adapted node type
 * @param <C> common type of direct children, or Object for unused child operations
 */
public interface ExternalNode<N, C> {
    /**
     * Returns the external Java representation root class handled by this adapter.
     */
    Class<N> nodeType();

    /** Returns the declared type of direct children, including automatic creation. */
    Class<C> childType();

    /** Returns the JSON-semantic type of {@code node}. */
    JsonType jsonType(N node);

    /** Returns the type implied by a concrete node class, or {@link JsonType#UNKNOWN}. */
    default JsonType jsonTypeOfClass(Class<?> nodeType) {
        return JsonType.UNKNOWN;
    }

    /** Returns the runtime classification corresponding to {@link #jsonType(Object)}. */
    default NodeKind nodeKind(N node) {
        switch (jsonType(node)) {
            case OBJECT: return NodeKind.OBJECT_EXTERNAL;
            case ARRAY: return NodeKind.ARRAY_EXTERNAL;
            case STRING: return NodeKind.VALUE_STRING_EXTERNAL;
            case NUMBER: return NodeKind.VALUE_NUMBER_EXTERNAL;
            case BOOLEAN: return NodeKind.VALUE_BOOLEAN_EXTERNAL;
            case NULL: return NodeKind.VALUE_NULL;
            default: return NodeKind.UNKNOWN;
        }
    }

    /**
     * Compares two nodes handled by this adapter using OBNT equality.
     * Both arguments are non-null. Object order is ignored, array order is
     * significant, and numeric values compare independently of numeric class.
     * The default traverses children through NodeWalker so heterogeneous
     * children and configured codecs retain their ordinary semantics.
     * Overrides must agree with cross-representation OBNT equality.
     */
    default boolean equals(N source, N target, NodeConfig config) {
        if (source == target) return true;
        JsonType type = jsonType(source);
        if (type != jsonType(target)) return false;
        switch (type) {
            case NULL:
                return true;
            case NUMBER:
                Number a = toNumber(source);
                Number b = toNumber(target);
                return a == null || b == null ? a == b : Numbers.compare(a, b) == 0;
            case STRING:
                return Objects.equals(toString(source), toString(target));
            case BOOLEAN:
                return Objects.equals(toBoolean(source), toBoolean(target));
            case OBJECT:
                if (sizeInObject(source) != sizeInObject(target)) return false;
                return !anyMatchObject(source, (key, value) -> {
                    C other = getInObject(target, key);
                    return (other == null && !containsInObject(target, key))
                            || !NodeWalker.equals(value, other, config);
                });
            case ARRAY:
                if (sizeInArray(source) != sizeInArray(target)) return false;
                Iterator<C> left = iteratorInArray(source);
                Iterator<C> right = iteratorInArray(target);
                while (left.hasNext() && right.hasNext()) {
                    if (!NodeWalker.equals(left.next(), right.next(), config)) return false;
                }
                return true;
            default:
                return Objects.equals(source, target);
        }
    }

    /**
     * Computes the OBNT hash of a non-null external node. Equal values must
     * have the same hash even across adapters and ordinary Java representations.
     * Use Numbers.hash for numeric values; object hash starts at 1 and sums
     * 31 * key hash + child hash, array hash starts at 1 and folds child hashes
     * in order with multiplier 31. JSON null hashes to zero.
     */
    default int hash(N node, NodeConfig config) {
        switch (jsonType(node)) {
            case NULL:
                return 0;
            case NUMBER:
                Number number = toNumber(node);
                return number == null ? 0 : Numbers.hash(number);
            case STRING:
                return Objects.hashCode(toString(node));
            case BOOLEAN:
                return Objects.hashCode(toBoolean(node));
            case OBJECT:
                final int[] objectHash = {1};
                forEachObject(node, (key, value) ->
                        objectHash[0] += 31 * key.hashCode() + NodeWalker.hash(value, config));
                return objectHash[0];
            case ARRAY:
                final int[] arrayHash = {1};
                forEachArray(node, (index, value) ->
                        arrayHash[0] = 31 * arrayHash[0] + NodeWalker.hash(value, config));
                return arrayHash[0];
            default:
                return node.hashCode();
        }
    }

    /** Returns the fail-fast exception for an unsupported operation. */
    static NodeException unsupported(String operation) {
        return new NodeException("unsupported external node operation '" + operation + "'");
    }

    /** Returns a strict string conversion, or Java null for a native JSON null. */
    default String toString(N node) {
        throw unsupported("toString");
    }


    /** Returns a strict number conversion, or Java null for a native JSON null. */
    default Number toNumber(N node) {
        throw unsupported("toNumber");
    }

    /** Returns a strict boolean conversion, or Java null for a native JSON null. */
    default Boolean toBoolean(N node) {
        throw unsupported("toBoolean");
    }

    /** Visits object members. */
    default void forEachObject(N node, BiConsumer<String, ? super C> consumer) {
        throw unsupported("forEachObject");
    }

    /** Returns whether an object member matches. */
    default boolean anyMatchObject(N node, BiPredicate<String, ? super C> predicate) {
        throw unsupported("anyMatchObject");
    }

    /** Replaces object values and reports identity changes. */
    default boolean replaceAllInObject(N node, BiFunction<String, Object, Object> mapper) {
        throw unsupported("replaceAllInObject");
    }

    /** Removes matching object members. */
    default boolean removeIfInObject(N node, BiPredicate<String, ? super C> predicate) {
        throw unsupported("removeIfInObject");
    }

    /** Visits array elements. */
    default void forEachArray(N node, IdxConsumer<? super C> consumer) {
        throw unsupported("forEachArray");
    }

    /** Returns whether an array element matches. */
    default boolean anyMatchInArray(N node, IdxPredicate<? super C> predicate) {
        throw unsupported("anyMatchArray");
    }

    /** Returns the object entry count. */
    default int sizeInObject(N node) {
        throw unsupported("sizeInObject");
    }

    /** Returns the array element count. */
    default int sizeInArray(N node) {
        throw unsupported("sizeInArray");
    }

    /** Returns an iterator over raw array elements. */
    default Iterator<C> iteratorInArray(N node) {
        throw unsupported("iteratorInArray");
    }

    /** Returns whether the object contains a key. */
    default boolean containsInObject(N node, String key) {
        throw unsupported("containsInObject");
    }

    /** Returns a live object key view. */
    default Set<String> keySetInObject(N node) {
        throw unsupported("keySetInObject");
    }

    /** Returns a live object entry view. */
    default Set<Map.Entry<String, Object>> entrySetInObject(N node) {
        throw unsupported("entrySetInObject");
    }

    /** Returns the original child for an object key; Java null alone does not imply absence. */
    default C getInObject(N node, String key) {
        throw unsupported("getInObject");
    }

    /** Returns the original child at an array index; Java null alone does not imply absence. */
    default C getInArray(N node, int idx) {
        throw unsupported("getInArray");
    }

    /** Associates a value with an object key and returns the previous value. */
    default C putInObject(N node, String key, Object value) {
        throw unsupported("putInObject");
    }

    /** Replaces an array value and returns the previous value. */
    default C setInArray(N node, int idx, Object value) {
        throw unsupported("setInArray");
    }

    /** Appends an array value. */
    default void addInArray(N node, Object value) {
        throw unsupported("addInArray");
    }

    /** Inserts an array value. */
    default void addInArray(N node, int idx, Object value) {
        throw unsupported("addInArray");
    }

    /** Removes and returns an object value. */
    default C removeInObject(N node, String key) {
        throw unsupported("removeInObject");
    }

    /** Removes and returns an array value. */
    default C removeInArray(N node, int idx) {
        throw unsupported("removeInArray");
    }

    /**
     * Returns a copy of {@code node}; adapters that support copying should
     * shallow-copy containers and share their children. By default, scalar
     * nodes are returned unchanged and other shapes are rejected.
     */
    default N copy(N node) {
        switch (jsonType(node)) {
            case NULL:
            case STRING:
            case NUMBER:
            case BOOLEAN:
                return node;
            default:
                throw unsupported("copy");
        }
    }

    /**
     * Returns a recursive copy of {@code node}.
     *
     * <p>Adapters for mutable object or array nodes must override this method.
     * Immutable trees may return the original node. The default rejects mutable
     * container shapes so framework deep-copy operations never silently alias a
     * subtree.</p>
     */
    default N deepCopy(N node) {
        JsonType type = jsonType(node);
        if (type.isObject() || type.isArray()) {
            throw unsupported("deepCopy");
        }
        return node;
    }

    /**
     * Creates a non-null native JSON scalar from a non-null Java
     * String, Number, or Boolean. Null conversion is handled by the framework.
     * Container and POJO conversion is performed by NodeMapper, not by this factory.
     */
    default N createValueNode(Object value) {
        throw unsupported("createValueNode");
    }

    /** Creates a mutable native object container for subsequent member writes. */
    default N createObjectNode(Class<?> clazz) {
        throw unsupported("createObjectNode");
    }

    /** Creates a mutable native array container for subsequent element writes. */
    default N createArrayNode(Class<?> clazz) {
        throw unsupported("createArrayNode");
    }


}
