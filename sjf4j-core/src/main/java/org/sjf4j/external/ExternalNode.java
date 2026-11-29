package org.sjf4j.external;

import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.Nodes;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;
import org.sjf4j.util.Types;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/**
 * Optional adapter for a homogeneous backend-native JSON tree.
 *
 * <p>{@code N} is the common root type of the tree, not {@code Object}.
 * Every existing node, including every child and JSON null, is a non-null
 * instance of {@code N}. Java {@code null} denotes an absent node in structural
 * reads, never an existing JSON null. Structural reads preserve native
 * node identity and representation; scalar conversions return Java values
 * and may return Java {@code null} for a native JSON null node.
 * Node arguments must be non-null. Invalid shapes and external write values
 * throw {@link NodeException}. Non-standard native node kinds may be classified
 * as {@link JsonType#UNKNOWN}.</p>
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
 * {@code size}. Access helpers distinguish missing from present JSON null. A
 * null array write index denotes append; existing indexes and {@code size} are
 * puttable.</p>
 *
 * <p>Supported mutations and mapped or entry values canonicalize Java
 * {@code null} to the native JSON null node. An adapter that supports
 * {@link #copy(Object)} should shallow-copy only the outer container and share
 * its children. The default {@code copy} returns scalar nodes unchanged and
 * rejects object, array, and unknown shapes. Factories
 * create native object or array containers for the adapter root or its
 * corresponding concrete shape. Only classification is mandatory; unsupported
 * operations fail fast by default, except where a method specifies another
 * default.</p>
 *
 * @param <N> common root type of the homogeneous external tree
 */
public interface ExternalNode<N> {
    /**
     * Returns the external Java representation root class handled by this adapter.
     */
    Class<N> nodeType();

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

    /** Returns the fail-fast exception for an unsupported operation. */
    static NodeException unsupported(String operation) {
        return new NodeException("unsupported external node operation '" + operation + "'");
    }

    /** Returns a strict string conversion. */
    default String toString(N node) {
        throw unsupported("toString");
    }


    /** Returns a strict number conversion. */
    default Number toNumber(N node) {
        throw unsupported("toNumber");
    }

    /** Returns a strict boolean conversion. */
    default Boolean toBoolean(N node) {
        throw unsupported("toBoolean");
    }

    /** Visits object members. */
    default void forEachObject(N node, BiConsumer<String, ? super N> consumer) {
        throw unsupported("forEachObject");
    }

    /** Returns whether an object member matches. */
    default boolean anyMatchObject(N node, BiPredicate<String, ? super N> predicate) {
        throw unsupported("anyMatchObject");
    }

    /** Replaces object values and reports identity changes. */
    default boolean replaceAllInObject(N node, BiFunction<String, Object, Object> mapper) {
        throw unsupported("replaceAllInObject");
    }

    /** Removes matching object members. */
    default boolean removeIfInObject(N node, BiPredicate<String, ? super N> predicate) {
        throw unsupported("removeIfInObject");
    }

    /** Visits array elements. */
    default void forEachArray(N node, IdxConsumer<? super N> consumer) {
        throw unsupported("forEachArray");
    }

    /** Returns whether an array element matches. */
    default boolean anyMatchInArray(N node, IdxPredicate<? super N> predicate) {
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

    /** Returns an iterator over non-null native array elements. */
    default Iterator<N> iteratorInArray(N node) {
        throw unsupported("iteratorInArray");
    }

    /** Returns whether the object contains a key, including a native JSON null. */
    default boolean containsInObject(N node, String key) {
        return getInObject(node, key) != null;
    }

    /** Returns a live object key view. */
    default Set<String> keySetInObject(N node) {
        throw unsupported("keySetInObject");
    }

    /** Returns an object entry view containing non-null native values. */
    default Set<Map.Entry<String, Object>> entrySetInObject(N node) {
        throw unsupported("entrySetInObject");
    }

    /** Returns the native child, or Java null for an absent key. */
    default N getInObject(N node, String key) {
        throw unsupported("getInObject");
    }

    /** Returns the native child, or Java null for an out-of-range index. */
    default N getInArray(N node, int idx) {
        throw unsupported("getInArray");
    }

    /** Fills {@code out} with gettable object-child metadata using the native child. */
    default void getAccessInObject(N node, String key, NodeWalker.Access out) {
        out.node = getInObject(node, key);
        out.present = out.node != null;
    }

    /** Fills {@code out} with settable object-child metadata. */
    default void putAccessInObject(N node, String key, NodeWalker.Access out) {
        throw unsupported("putAccessInObject");
    }

    /** Fills {@code out} with gettable array-child metadata using the native child. */
    default void getAccessInArray(N node, int idx, NodeWalker.Access out) {
        out.node = getInArray(node, idx);
        out.present = out.node != null;
    }

    /** Fills {@code out} with settable array-child metadata; null index means append. */
    default void putAccessInArray(N node, Integer idx, NodeWalker.Access out) {
        throw unsupported("putAccessInArray");
    }

    /** Associates a value with an object key and returns the previous value. */
    default N putInObject(N node, String key, Object value) {
        throw unsupported("putInObject");
    }

    /** Replaces an array value and returns the previous value. */
    default N setInArray(N node, int idx, Object value) {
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
    default N removeInObject(N node, String key) {
        throw unsupported("removeInObject");
    }

    /** Removes and returns an array value. */
    default N removeInArray(N node, int idx) {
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
     * Creates a native JSON value (including native JSON null) from a Java
     * String, Number, Boolean, or null. Container and POJO conversion is
     * performed by NodeMapper, not by this factory.
     */
    default N createValueNode(Object value) {
        throw unsupported("createValueNode");
    }

    /** Creates a native object container. */
    default N createObjectNode(Class<?> clazz) {
        throw unsupported("createObjectNode");
    }

    /**
     * Constructs a complete native object or array from an OBNT source.
     *
     * <p>Mutable adapters use this default implementation to populate their
     * native containers; immutable adapters may override it to build the same
     * shape atomically. The source is not modified. Nested values are converted
     * using the supplied runtime config.
     *
     * <p>This is a mapping capability, not a streaming binding constructor.
     * StreamingIO does not route native targets through readRaw(NodeConfig) and this
     * method to create immutable trees.</p>
     */
    default N convertContainer(Class<?> clazz, Object source, NodeConfig config) {
        Class<N> nativeType = nodeType();
        switch (JsonType.of(source)) {
            case OBJECT: {
                N target = createObjectNode(clazz);
                NodeWalker.forEachObject(source, (name, value) ->
                        putInObject(target, name, NodeMapper.convert(value, nativeType, false, config)));
                return target;
            }
            case ARRAY: {
                N target = createArrayNode(clazz);
                NodeWalker.forEachArray(source, (index, value) ->
                        addInArray(target, NodeMapper.convert(value, nativeType, false, config)));
                return target;
            }
            default:
                throw new NodeException("expected object or array node, but was " + Types.name(source));
        }
    }


    /** Creates a native array container. */
    default N createArrayNode(Class<?> clazz) {
        throw unsupported("createArrayNode");
    }


}
