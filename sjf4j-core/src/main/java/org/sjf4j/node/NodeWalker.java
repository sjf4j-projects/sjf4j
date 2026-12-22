package org.sjf4j.node;

import java.util.Objects;
import org.sjf4j.util.Numbers;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Asserts;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;
import org.sjf4j.util.Optionals;
import org.sjf4j.util.Types;

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Type;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Structural access and traversal over native and supported external OBNT
 * representations. Gettable POJO properties participate in object views; indexed
 * mutations depend on whether an array representation supports them.
 * <p>
 * Optional containers are transparent when accessing their members; child values
 * retain their stored Java representations. Walk traversal uses JSON-semantic
 * shapes but passes each stored Java value to its visitor. Mutations of a present
 * Optional container operate on its contained object or array, retaining the
 * wrapper and the physical child-value write contract. Empty wrappers cannot be
 * populated in place; a replacement must be created and stored at the owning location.
 */
public final class NodeWalker {

    /**
     * Identity sentinel for an absent node, distinct from a present JSON null.
     * Its runtime kind is {@link NodeKind#MISSING}. This is not an OBNT node and
     * must not be stored in a node graph.
     */
    public static final Object MISSING = new Object();


    /**
     * Visits each gettable member in an object node. Values retain their stored Java representations.
     */
    @SuppressWarnings("unchecked")
    public static void forEachObject(Object node, BiConsumer<String, Object> consumer) {
        NodeKind.requireObnt(node);
        Asserts.notNull(consumer, "consumer");
        if (node == null) return;
        if (node instanceof Map) {
            ((Map<String, Object>) node).forEach((key, value) -> {
                NodeKind.requireObnt(value);
                consumer.accept(key, value);
            });
            return;
        }
        if (node instanceof JsonObject) {
            ((JsonObject) node).forEach((key, value) -> {
                NodeKind.requireObnt(value);
                consumer.accept(key, value);
            });
            return;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType jt = ti.externalNode.jsonType(node);
            if (jt == JsonType.NULL) return;
            if (jt == JsonType.OBJECT) {
                ti.externalNode.forEachObject(node, (key, value) -> {
                    NodeKind.requireObnt(value);
                    consumer.accept(key, value);
                });
                return;
            }
        }
        if (ti.pojoInfo != null) {
            for (PropertyInfo propertyInfo : ti.pojoInfo.gettableProperties) {
                Object value = propertyInfo.invokeGetter(node);
                NodeKind.requireObnt(value);
                consumer.accept(propertyInfo.name, value);
            }
            return;
        }
        if (ti.optionalKind != null) {
            forEachObject(Optionals.unwrap(node, ti.optionalKind), consumer);
            return;
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns true if any gettable object entry matches the predicate.
     */
    @SuppressWarnings("unchecked")
    public static boolean anyMatchInObject(Object node, BiPredicate<String, Object> predicate) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(predicate, "predicate");
        if (node instanceof Map) {
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) node).entrySet()) {
                NodeKind.requireObnt(entry.getValue());
                if (predicate.test(entry.getKey(), entry.getValue())) {
                    return true;
                }
            }
            return false;
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).anyMatch((key, value) -> {
                NodeKind.requireObnt(value);
                return predicate.test(key, value);
            });
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.anyMatchObject(node, (key, value) -> {
                    NodeKind.requireObnt(value);
                    return predicate.test(key, value);
                });
            }
        }
        if (ti.pojoInfo != null) {
            for (PropertyInfo propertyInfo : ti.pojoInfo.gettableProperties) {
                Object value = propertyInfo.invokeGetter(node);
                NodeKind.requireObnt(value);
                if (predicate.test(propertyInfo.name, value)) {
                    return true;
                }
            }
            return false;
        }
        if (ti.optionalKind != null) {
            return anyMatchInObject(Optionals.unwrap(node, ti.optionalKind), predicate);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }


    /**
     * Replaces object-entry values in place using the given mapper.
     * <p>
     * The mapper receives each gettable-and-settable entry key and current value,
     * and returns the new value to store. Returns true when at least one entry
     * changes by reference.
     */
    @SuppressWarnings("unchecked")
    public static boolean replaceAllInObject(Object node, BiFunction<String, Object, Object> replacer) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(replacer, "replacer");
        if (node instanceof Map) {
            boolean changed = false;
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) node).entrySet()) {
                Object oldValue = entry.getValue();
                NodeKind.requireObnt(oldValue);
                Object newValue = replacer.apply(entry.getKey(), oldValue);
                NodeKind.requireObnt(newValue);
                if (oldValue != newValue) {
                    entry.setValue(newValue);
                    changed = true;
                }
            }
            return changed;
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).replaceAll((key, value) -> {
                NodeKind.requireObnt(value);
                Object replacement = replacer.apply(key, value);
                NodeKind.requireObnt(replacement);
                return replacement;
            });
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.replaceAllInObject(node, (key, value) -> {
                    NodeKind.requireObnt(value);
                    Object replacement = replacer.apply(key, value);
                    NodeKind.requireObnt(replacement);
                    return replacement;
                });
            }
        }
        if (ti.pojoInfo != null) {
            boolean changed = false;
            for (PropertyInfo propertyInfo : ti.pojoInfo.gettableProperties) {
                if (!propertyInfo.settable) continue;
                Object oldValue = propertyInfo.invokeGetter(node);
                NodeKind.requireObnt(oldValue);
                Object newValue = replacer.apply(propertyInfo.name, oldValue);
                NodeKind.requireObnt(newValue);
                if (oldValue != newValue) {
                    propertyInfo.invokeSetter(node, newValue);
                    changed = true;
                }
            }
            return changed;
        }
        if (ti.optionalKind != null) {
            return replaceAllInObject(Optionals.unwrap(node, ti.optionalKind), replacer);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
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
    @SuppressWarnings("unchecked")
    public static boolean removeIfInObject(Object node, BiPredicate<String, Object> predicate) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(predicate, "predicate");

        if (node instanceof Map) {
            return ((Map<String, Object>) node).entrySet().removeIf(entry -> {
                NodeKind.requireObnt(entry.getValue());
                return predicate.test(entry.getKey(), entry.getValue());
            });
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).removeIf(entry -> {
                NodeKind.requireObnt(entry.getValue());
                return predicate.test(entry.getKey(), entry.getValue());
            });
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.removeIfInObject(node, (key, value) -> {
                    NodeKind.requireObnt(value);
                    return predicate.test(key, value);
                });
            }
        }
        if (ti.pojoInfo != null) {
            return false;
        }
        if (ti.optionalKind != null) {
            return removeIfInObject(Optionals.unwrap(node, ti.optionalKind), predicate);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }


    /**
     * Visits each element in an array node. Values retain their stored Java representations.
     */
    @SuppressWarnings("unchecked")
    public static void forEachArray(Object node, IdxConsumer<Object> consumer) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(consumer, "consumer");
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            if (list instanceof RandomAccess) {
                for (int i = 0, len = list.size(); i < len; i++) {
                    Object value = list.get(i);
                    NodeKind.requireObnt(value);
                    consumer.accept(i, value);
                }
            } else {
                int i = 0;
                for (Object value : list) {
                    NodeKind.requireObnt(value);
                    consumer.accept(i++, value);
                }
            }
            return;
        }
        if (node instanceof JsonArray) {
            ((JsonArray) node).forEach((idx, value) -> {
                NodeKind.requireObnt(value);
                consumer.accept(idx, value);
            });
            return;
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            for (int i = 0; i < len; i++) {
                Object value = Array.get(node, i);
                NodeKind.requireObnt(value);
                consumer.accept(i, value);
            }
            return;
        }
        if (node instanceof Set) {
            Set<Object> set = (Set<Object>) node;
            int i = 0;
            for (Object v : set) {
                NodeKind.requireObnt(v);
                consumer.accept(i++, v);
            }
            return;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                ti.externalNode.forEachArray(node, (idx, value) -> {
                    NodeKind.requireObnt(value);
                    consumer.accept(idx, value);
                });
                return;
            }
        }
        if (ti.optionalKind != null) {
            forEachArray(Optionals.unwrap(node, ti.optionalKind), consumer);
            return;
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns true if any element matches the predicate.
     */
    @SuppressWarnings("unchecked")
    public static boolean anyMatchInArray(Object node, IdxPredicate<Object> predicate) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(predicate, "predicate");
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            if (list instanceof RandomAccess) {
                for (int i = 0, len = list.size(); i < len; i++) {
                        Object value = list.get(i);
                    NodeKind.requireObnt(value);
                    if (predicate.test(i, value)) return true;
                }
            } else {
                int i = 0;
                for (Object value : list) {
                    NodeKind.requireObnt(value);
                    if (predicate.test(i++, value)) return true;
                }
            }
            return false;
        }
        if (node instanceof JsonArray) {
            JsonArray ja = (JsonArray) node;
            for (int i = 0, len = ja.size(); i < len; i++) {
                Object value = ja.getNode(i);
                NodeKind.requireObnt(value);
                if (predicate.test(i, value)) return true;
            }
            return false;
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            for (int i = 0; i < len; i++) {
                Object value = Array.get(node, i);
                NodeKind.requireObnt(value);
                if (predicate.test(i, value)) return true;
            }
            return false;
        }
        if (node instanceof Set) {
            Set<Object> set = (Set<Object>) node;
            int i = 0;
            for (Object v : set) {
                NodeKind.requireObnt(v);
                if (predicate.test(i++, v)) return true;
            }
            return false;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                return ti.externalNode.anyMatchInArray(node, (index, value) -> {
                    NodeKind.requireObnt(value);
                    return predicate.test(index, value);
                });
            }
        }
        if (ti.optionalKind != null) {
            return anyMatchInArray(Optionals.unwrap(node, ti.optionalKind), predicate);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns the number of gettable members in an object node.
     */
    public static int sizeInObject(Object node) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof Map) {
            return ((Map<?, ?>) node).size();
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).size();
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.sizeInObject(node);
            }
        }
        if (ti.pojoInfo != null) {
            return ti.pojoInfo.gettableProperties.length;
        }
        if (ti.optionalKind != null) {
            return sizeInObject(Optionals.unwrap(node, ti.optionalKind));
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns the number of elements in an array node.
     */
    public static int sizeInArray(Object node) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof List) {
            return ((List<?>) node).size();
        }
        if (node instanceof JsonArray) {
            return ((JsonArray) node).size();
        }
        if (node.getClass().isArray()) {
            return Array.getLength(node);
        }
        if (node instanceof Set) {
            return ((Set<?>) node).size();
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                return ti.externalNode.sizeInArray(node);
            }
        }
        if (ti.optionalKind != null) {
            return sizeInArray(Optionals.unwrap(node, ti.optionalKind));
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns the gettable key set for an object node.
     * <p>
     * Map and {@link JsonObject} inputs return their live key views. POJO inputs
      * return the structural gettable-property key view; callers must treat it as
     * read-only metadata.
     */
    @SuppressWarnings("unchecked")
    public static Set<String> keySetInObject(Object node) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof Map) {
            return ((Map<String, Object>) node).keySet();
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).keySet();
        }
        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.keySetInObject(node);
            }
        }
        if (ti.pojoInfo != null) {
            PojoInfo pi = ti.pojoInfo;
            if (pi.gettableProperties.length == 0) return Collections.emptySet();
            return new AbstractSet<String>() {
                @Override
                public Iterator<String> iterator() {
                    return new Iterator<String>() {
                        private int index;

                        @Override
                        public boolean hasNext() {
                            return index < pi.gettableProperties.length;
                        }

                        @Override
                        public String next() {
                            if (!hasNext()) throw new NoSuchElementException();
                            return pi.gettableProperties[index++].name;
                        }
                    };
                }

                @Override
                public int size() {
                    return pi.gettableProperties.length;
                }

                @Override
                public boolean contains(Object key) {
                    if (!(key instanceof String)) {
                        return false;
                    }

                    PropertyInfo property = pi.getPropertyNoAlias((String) key);
                    return property != null && property.gettable;
                }
            };

        }
        if (ti.optionalKind != null) {
            return keySetInObject(Optionals.unwrap(node, ti.optionalKind));
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns the gettable member set for an object node.
     * <p>
     * Map and {@link JsonObject} inputs return live entry views. POJO inputs
      * return a read-only projection of gettable properties; modifying returned
     * entries does not write back to the POJO.
     */
    @SuppressWarnings("unchecked")
    public static Set<Map.Entry<String, Object>> entrySetInObject(Object node) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof Map) {
            return _checkedEntrySet(((Map<String, Object>) node).entrySet());
        }
        if (node instanceof JsonObject) {
            return _checkedEntrySet(((JsonObject) node).entrySet());
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return _checkedEntrySet(ti.externalNode.entrySetInObject(node));
            }
        }
        if (ti.pojoInfo != null) {
            PojoInfo pi = ti.pojoInfo;
            if (pi.gettableProperties.length == 0) {
                return Collections.emptySet();
            }
            return new AbstractSet<Map.Entry<String, Object>>() {
                @Override
                public Iterator<Map.Entry<String, Object>> iterator() {
                    return new Iterator<Map.Entry<String, Object>>() {
                        private int index;
                        @Override
                        public boolean hasNext() {
                            return index < pi.gettableProperties.length;
                        }
                        @Override
                        public Map.Entry<String, Object> next() {
                            if (!hasNext()) {
                                throw new NoSuchElementException();
                            }
                            PropertyInfo propertyInfo = pi.gettableProperties[index++];
                            Object value = propertyInfo.invokeGetter(node);
                            NodeKind.requireObnt(value);
                            return new AbstractMap.SimpleImmutableEntry<>(propertyInfo.name, value);
                        }
                    };
                }

                @Override
                public int size() {
                    return pi.gettableProperties.length;
                }
            };
        }
        if (ti.optionalKind != null) {
            return entrySetInObject(Optionals.unwrap(node, ti.optionalKind));
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    private static Iterator<Object> _checkedIterator(Iterator<Object> source) {
        return new Iterator<Object>() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Object next() {
                Object value = source.next();
                NodeKind.requireObnt(value);
                return value;
            }

            @Override
            public void remove() {
                source.remove();
            }
        };
    }

    private static Set<Map.Entry<String, Object>> _checkedEntrySet(
            Set<Map.Entry<String, Object>> source) {
        return new AbstractSet<Map.Entry<String, Object>>() {
            @Override
            public Iterator<Map.Entry<String, Object>> iterator() {
                Iterator<Map.Entry<String, Object>> iterator = source.iterator();
                return new Iterator<Map.Entry<String, Object>>() {
                    @Override
                    public boolean hasNext() {
                        return iterator.hasNext();
                    }

                    @Override
                    public Map.Entry<String, Object> next() {
                        Map.Entry<String, Object> entry = iterator.next();
                        NodeKind.requireObnt(entry.getValue());
                        return new Map.Entry<String, Object>() {
                            @Override
                            public String getKey() {
                                return entry.getKey();
                            }

                            @Override
                            public Object getValue() {
                                Object value = entry.getValue();
                                NodeKind.requireObnt(value);
                                return value;
                            }

                            @Override
                            public Object setValue(Object value) {
                                NodeKind.requireObnt(value);
                                return entry.setValue(value);
                            }

                            @Override
                            public boolean equals(Object other) {
                                return entry.equals(other);
                            }

                            @Override
                            public int hashCode() {
                                return entry.hashCode();
                            }
                        };
                    }

                    @Override
                    public void remove() {
                        iterator.remove();
                    }
                };
            }

            @Override
            public int size() {
                return source.size();
            }
        };
    }

    /**
     * Returns an iterator over an array node.
     */
    @SuppressWarnings("unchecked")
    public static Iterator<Object> iteratorInArray(Object node) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof List) {
            return _checkedIterator(((List<Object>) node).iterator());
        }
        if (node instanceof JsonArray) {
            return _checkedIterator(((JsonArray) node).iterator());
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            return new Iterator<Object>() {
                int i = 0;
                public boolean hasNext() {
                    return i < len;
                }
                public Object next() {
                    if (i >= len) throw new NoSuchElementException();
                    Object value = Array.get(node, i++);
                    NodeKind.requireObnt(value);
                    return value;
                }
            };
        }
        if (node instanceof Set) {
            return _checkedIterator(((Set<Object>) node).iterator());
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                return _checkedIterator(ti.externalNode.iteratorInArray(node));
            }
        }
        if (ti.optionalKind != null) {
            return iteratorInArray(Optionals.unwrap(node, ti.optionalKind));
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Returns true when an object node contains a gettable key.
     */
    @SuppressWarnings("unchecked")
    public static boolean containsInObject(Object node, String key) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        if (node instanceof Map) {
            return ((Map<String, Object>) node).containsKey(key);
        }
        if (node instanceof JsonObject) {
            return ((JsonObject) node).containsKey(key);
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                return ti.externalNode.containsInObject(node, key);
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo propertyInfo = ti.pojoInfo.getPropertyNoAlias(key);
            return propertyInfo != null && propertyInfo.gettable;
        }
        if (ti.optionalKind != null) {
            return containsInObject(Optionals.unwrap(node, ti.optionalKind), key);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Returns whether an index is valid for an indexed array node.
     * Negative indexes are normalized against current size.
     * Java Set does not support indexed access.
     */
    public static boolean containsInArray(Object node, int idx) {
        NodeKind.requireObnt(node);
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node instanceof Set) {
            throw new NodeException("Java Set does not support indexed access");
        }
        int len = sizeInArray(node);
        idx = idx < 0 ? len + idx : idx;
        return idx >= 0 && idx < len;
    }

    /**
     * Gets a value by key from an object node.
     * <p>
     * Only gettable members participate in this view. For POJO representations, properties
     * without a getter behave as absent and return {@code null}. The returned child value is stored
     * as-is; no JSON-shape conversion is performed.
     */
    public static Object getInObject(Object node, String key) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        Object value = _getInObject(node, key, true);
        NodeKind.requireObnt(value);
        return value;
    }

    /**
     * Reads an object member, returning null for missing members or non-object
     * owners. Optional owners are transparent; stored child wrappers are retained.
     * Getter and adapter errors propagate. Use {@link #tryAccessForGetInObject} when
     * present-null must be distinguished from missing.
     */
    public static Object tryGetInObject(Object node, String key) {
        NodeKind.requireObnt(node);
        Asserts.notNull(key, "key");
        Object value = _getInObject(node, key, false);
        NodeKind.requireObnt(value);
        return value;
    }

    private static Object _getInObject(Object node, String key, boolean strict) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof Map) {
            return ((Map<?, ?>) node).get(key);
        }
        if (node instanceof JsonObject && (strict || node.getClass() == JsonObject.class)) {
            return ((JsonObject) node).getNode(key);
        }
        if (!strict) {
            if (node instanceof JsonArray) return null;
            if (node instanceof Optional<?>) {
                do {
                    node = ((Optional<?>) node).orElse(null);
                } while (node instanceof Optional<?>);
                return _getInObject(node, key, false);
            }
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = strict || node instanceof JsonObject
                    ? ti.externalNode.jsonType(node) : ti.externalNode.nodeKind(node).jsonType();
            if (shape == JsonType.OBJECT) {
                return ti.externalNode.getInObject(node, key);
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo property = ti.pojoInfo.getPropertyNoAlias(key);
            if (property != null && property.gettable) return property.invokeGetter(node);
            return ti.pojoInfo.isJojo ? ((JsonObject) node).getNode(key) : null;
        }
        if (ti.optionalKind != null && strict) {
            return getInObject(Optionals.unwrap(node, ti.optionalKind), key);
        }
        if (strict || node instanceof JsonObject) {
            throw new NodeException("expected object node, but was " + Types.name(node));
        }
        return null;
    }

    /**
     * Reads a gettable object member and converts it to ValueRaw
     * without traversing structural nodes. A declared POJO/JOJO property's
     * explicit codec takes precedence over the configured type format.
     * Other members use the configured type codec. Missing members and
     * empty Optional values return Java null; non-codec nodes retain their
     * representation, including native external nulls and unknown values.
     *
     * @throws NodeException if the owner is not an object node
     */
    public static Object valueRawInObject(Object node, String key, NodeConfig config) {
        NodeKind.requireObnt(node);
        return _valueRawInObject(node, key, null, true, config);
    }

    /**
     * Reads and converts a member to ValueRaw in {@code out.node}, retaining physical
     * presence and the selected logical representation in {@code out.kind}.
     * Missing members have null node and MISSING kind. A present logical null
     * has VALUE_NULL kind. A present unknown value retains its identity and UNKNOWN
     * kind. Map/List codec encodings remain atomic value kinds.
     */
    public static void accessForValueRawInObject(Object node, String key, Access out, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(out, "out");
        _valueRawInObject(node, key, out, true, config);
    }

    /**
     * Like {@link #accessForValueRawInObject}, but reports non-object owners
     * (including empty Optional owners) as absent. Getter/codec errors propagate.
     */
    public static void tryAccessForValueRawInObject(Object node, String key, Access out, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(out, "out");
        _valueRawInObject(node, key, out, false, config);
    }

    private static Object _valueRawInObject(Object node, String key, Access out,
                                            boolean strict, NodeConfig config) {
        NodeKind.requireObnt(node);
        Asserts.notNull(key, "key");
        Asserts.notNull(config, "config");
        if (out != null) {
            out.node = null;
            out.kind = NodeKind.MISSING;
            out.present = false;
        }
        node = Optionals.unwrapAll(node);
        if (strict) Asserts.notNull(node, "node");
        if (node == null) return null;

        Object value;
        if (node instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) node;
            value = map.get(key);
            if (out != null && value == null && !map.containsKey(key)) return null;
        } else if (node.getClass() == JsonObject.class) {
            JsonObject jo = (JsonObject) node;
            value = jo.getNode(key);
            if (out != null && value == null && !jo.containsKey(key)) return null;
        } else {
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.pojoInfo != null) {
                PropertyInfo property = ti.pojoInfo.getPropertyNoAlias(key);
                if (property != null && property.gettable) {
                    value = property.invokeGetter(node);
                    if (out != null) out.present = true;
                    return NodeMapper.toValueRaw(value, property.valueInfo, out, config);
                }
                if (!ti.pojoInfo.isJojo) return null;
            }

            // The metadata-free strict read of a JsonObject subclass uses its
            // object view; holder-based reads require the registered shape.
            if (out == null && strict && node instanceof JsonObject) {
                value = ((JsonObject) node).getNode(key);
            } else if (!strict && node instanceof JsonArray) {
                return null;
            } else if (ti.externalNode != null
                    && (strict || node instanceof JsonObject
                    ? ti.externalNode.jsonType(node) : ti.externalNode.nodeKind(node).jsonType()) == JsonType.OBJECT) {
                value = ti.externalNode.getInObject(node, key);
                if (out != null && value == null && !ti.externalNode.containsInObject(node, key)) return null;
            } else if (ti.pojoInfo != null && ti.pojoInfo.isJojo) {
                JsonObject jo = (JsonObject) node;
                value = jo.getNode(key);
                if (out != null && value == null && !jo.containsKey(key)) return null;
            } else {
                if (strict || node instanceof JsonObject) {
                    throw new NodeException("expected object node, but was " + Types.name(node));
                }
                return null;
            }
        }
        if (out != null) out.present = true;
        return NodeMapper.toValueRaw(value, null, out, config);
    }

    /**
     * Gets a value by key from an object node and converts it to the
     * requested target type.
     */
    public static <T> T getInObject(Object node, String key, Class<T> clazz) {
        NodeKind.requireObnt(node);
        Asserts.notNull(clazz, "clazz");
        Object sub = getInObject(node, key);
        return NodeMapper.to(sub, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Gets a value by index from an array node.
     * <p>
     * Negative indexes are supported ({@code -1} means last element). For List
     * and Java arrays, out-of-range access returns {@code null}. Java Set rejects
     * indexed access. JsonArray behavior
     * follows {@link JsonArray#getNode(int)}. The returned child value retains its stored
     * Java representation.
     */
    public static Object getInArray(Object node, int idx) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Object value = _getInArray(node, idx, true);
        NodeKind.requireObnt(value);
        return value;
    }

    /**
     * Reads an indexed element, returning null for missing elements or non-indexed
     * owners (including Set). Negative indexes and transparent Optional owners
     * are supported; stored child wrappers are retained. Adapter errors propagate.
     * Use {@link #tryAccessForGetInArray} when present-null must be distinguished from missing.
     */
    public static Object tryGetInArray(Object node, int idx) {
        NodeKind.requireObnt(node);
        Object value = _getInArray(node, idx, false);
        NodeKind.requireObnt(value);
        return value;
    }

    private static Object _getInArray(Object node, int idx, boolean strict) {
        NodeKind.requireObnt(node);
        if (node == null) return null;
        if (node instanceof List) {
            List<?> list = (List<?>) node;
            int size = list.size();
            idx = idx < 0 ? size + idx : idx;
            return idx >= 0 && idx < size ? list.get(idx) : null;
        }
        if (node instanceof JsonArray) {
            return ((JsonArray) node).getNode(idx);
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            idx = idx < 0 ? len + idx : idx;
            return idx >= 0 && idx < len ? Array.get(node, idx) : null;
        }
        if (node instanceof Set) {
            if (strict) throw new NodeException("Java Set does not support indexed access");
            return null;
        }
        if (!strict) {
            if (node instanceof Map || node instanceof JsonObject) return null;
            if (node instanceof Optional<?>) {
                do {
                    node = ((Optional<?>) node).orElse(null);
                } while (node instanceof Optional<?>);
                return _getInArray(node, idx, false);
            }
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = strict ? ti.externalNode.jsonType(node) : ti.externalNode.nodeKind(node).jsonType();
            if (shape == JsonType.ARRAY) {
                return ti.externalNode.getInArray(node, idx);
            }
        }
        if (ti.optionalKind != null && strict) {
            return getInArray(Optionals.unwrap(node, ti.optionalKind), idx);
        }
        if (strict) throw new NodeException("expected array node, but was " + Types.name(node));
        return null;
    }

    /**
     * Gets a value by index from an array node and converts it to the
     * requested target type.
     */
    public static <T> T getInArray(Object node, int idx, Class<T> clazz) {
        NodeKind.requireObnt(node);
        Asserts.notNull(clazz, "clazz");
        Object sub = getInArray(node, idx);
        return NodeMapper.to(sub, clazz, NodeConfig.DEFAULT);
    }

    /**
     * Mutable holder used by access helpers to report child-value metadata.
     * <p>
     * Callers typically reuse one instance across repeated lookups to avoid
     * allocating short-lived result wrappers.
     * <p>
     * {@code accessForGetIn*} and {@code tryAccessForGetIn*} fill {@link #node} and
     * {@link #present} for reads. ValueRaw object access fills the converted
     * {@link #node}, {@link #kind} and {@link #present}.
     * {@code accessForPutIn*} fills {@link #node},
     * {@link #type}, and {@link #puttable} for writes and auto-create paths.
     * With {@code read=false}, write access clears {@link #node} without reading
     * the child. Fields not populated by the current operation must not be read.
     */
    public static class Access {
        /** child value (can be null) */
        public Object node;
        /** Logical representation selected by ValueRaw conversion, not the raw Java class. */
        public NodeKind kind;
        /** static Type of child resolved by the access helper */
        public Type type;
        /** whether the child location currently exists, even when its value is null */
        public boolean present;
        /**
         * Whether the location is structurally addressable for writing or creation.
         * Mutation itself may still fail, for example on an immutable container.
         */
        public boolean puttable;

        /** Reports a missing ValueRaw selection without converting the absence sentinel. */
        public Object missingValueRaw() {
            node = null;
            kind = NodeKind.MISSING;
            present = false;
            return MISSING;
        }
    }

    /**
     * Resolves gettable object-child access and fills {@link Access}.
     * <p>
     * The output distinguishes present-null from missing values under read
     * semantics. Settable-only POJO properties are not gettable and therefore are
     * reported as absent.
     */
    public static void accessForGetInObject(Object node, String key, Access out) {
        NodeKind.requireObnt(node);
        _accessForGetInObject(node, key, out, true);
    }

    /**
     * Reads an object member, reporting non-object inputs as absent.
     * Present null values remain present; errors from getters or adapters propagate.
     */
    public static void tryAccessForGetInObject(Object node, String key, Access out) {
        NodeKind.requireObnt(node);
        _accessForGetInObject(node, key, out, false);
    }

    @SuppressWarnings("unchecked")
    private static void _accessForGetInObject(Object node, String key, Access out, boolean strict) {
        NodeKind.requireObnt(node);
        if (strict) Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        Asserts.notNull(out, "out");

        out.node = null;
        out.present = false;
        if (node == null) return;
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            out.node = map.get(key);
            NodeKind.requireObnt(out.node);
            out.present = out.node != null || map.containsKey(key);
            return;
        }
        if (node.getClass() == JsonObject.class) {
            JsonObject jo = (JsonObject) node;
            out.node = jo.getNode(key);
            NodeKind.requireObnt(out.node);
            out.present = out.node != null || jo.containsKey(key);
            return;
        }

        if (!strict) {
            if (node instanceof JsonArray) return;
            if (node instanceof Optional<?>) {
                do {
                    node = ((Optional<?>) node).orElse(null);
                } while (node instanceof Optional<?>);
                _accessForGetInObject(node, key, out, false);
                return;
            }
        }
        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = strict || node instanceof JsonObject
                    ? ti.externalNode.jsonType(node) : ti.externalNode.nodeKind(node).jsonType();
            if (shape == JsonType.OBJECT) {
                out.node = ti.externalNode.getInObject(node, key);
                NodeKind.requireObnt(out.node);
                out.present = out.node != null || ti.externalNode.containsInObject(node, key);
                return;
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo property = ti.pojoInfo.getPropertyNoAlias(key);
            if (property != null && property.gettable) {
                out.node = property.invokeGetter(node);
            NodeKind.requireObnt(out.node);
                out.present = true;
            } else if (ti.pojoInfo.isJojo) {
                JsonObject jo = (JsonObject) node;
                out.node = jo.getNode(key);
                NodeKind.requireObnt(out.node);
                out.present = out.node != null || jo.containsKey(key);
            }
            return;
        }
        if (ti.optionalKind != null) {
            if (strict) _accessForGetInObject(Optionals.unwrap(node, ti.optionalKind), key, out, true);
            return;
        }
        if (strict || node instanceof JsonObject) {
            throw new NodeException("expected object node, but was " + Types.name(node));
        }
    }


    /**
     * Resolves settable object-child access and fills {@link Access} with node/type metadata.
     * <p>
     * The output describes the current child value, inferred static type, and
     * whether public write APIs can create or replace content at this location.
     */
    public static void accessForPutInObject(Object node, Type type, String key, Access out) {
        NodeKind.requireObnt(node);
        accessForPutInObject(node, type, key, out, true);
    }

    /**
     * Resolves object-child write metadata. When {@code read} is false,
     * clears the child value without invoking its getter or reading the member.
     */
    public static void accessForPutInObject(Object node, Type type, String key, Access out, boolean read) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        Asserts.notNull(out, "out");

        out.node = null;
        out.puttable = false;
        if (node instanceof Map) {
            if (read) { out.node = ((Map<?, ?>) node).get(key); NodeKind.requireObnt(out.node); }
            out.type = Types.resolveTypeArgument(type, Map.class, 1);
            out.puttable = true;
            return;
        }
        if (node.getClass() == JsonObject.class) {
            JsonObject jo = (JsonObject) node;
            if (read) { out.node = jo.getNode(key); NodeKind.requireObnt(out.node); }
            out.type = Object.class;
            out.puttable = true;
            return;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                out.type = ti.externalNode.childType();
                out.puttable = true;
                if (read) { out.node = ti.externalNode.getInObject(node, key); NodeKind.requireObnt(out.node); }
                return;
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo propertyInfo = ti.pojoInfo.getPropertyNoAlias(key);
            if (propertyInfo != null) {
                out.type = propertyInfo.genericDependent
                        ? Types.resolveMemberType(type, ti.clazz, propertyInfo.type) : propertyInfo.type;
                out.puttable = propertyInfo.settable;
                if (read && propertyInfo.gettable) {
                    out.node = propertyInfo.invokeGetter(node);
            NodeKind.requireObnt(out.node);
                }
                return;
            }
            if (ti.pojoInfo.isJojo) {
                JsonObject jo = (JsonObject) node;
                if (read) { out.node = jo.getNode(key); NodeKind.requireObnt(out.node); }
                out.type = Object.class;
                out.puttable = true;
                return;
            }
            out.node = null;
            out.type = Object.class;
            out.puttable = false;
            return;
        }
        if (ti.optionalKind != null) {
            Object content = Optionals.unwrap(node, ti.optionalKind);
            Type contentType = Optionals.contentType(type, ti.optionalKind);
            if (contentType == Object.class && content != null) contentType = content.getClass();
            accessForPutInObject(content, contentType, key, out, read);
            return;
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Resolves gettable array-child access and fills {@link Access}.
     * <p>
     * The output distinguishes present-null from missing values under read
     * semantics. Negative indexes are normalized.
     */
    public static void accessForGetInArray(Object node, int idx, Access out) {
        NodeKind.requireObnt(node);
        _accessForGetInArray(node, idx, out, true);
    }

    /**
     * Reads an indexed array element, reporting non-indexed inputs as absent.
     * Present null values remain present; errors from adapters propagate.
     */
    public static void tryAccessForGetInArray(Object node, int idx, Access out) {
        NodeKind.requireObnt(node);
        _accessForGetInArray(node, idx, out, false);
    }

    @SuppressWarnings("unchecked")
    private static void _accessForGetInArray(Object node, int idx, Access out, boolean strict) {
        NodeKind.requireObnt(node);
        if (strict) Asserts.notNull(node, "node");
        Asserts.notNull(out, "out");

        out.node = null;
        out.present = false;
        if (node == null) return;
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            int size = list.size();
            idx = idx < 0 ? size + idx : idx;
            if (idx >= 0 && idx < size) {
                out.node = list.get(idx);
            NodeKind.requireObnt(out.node);
                out.present = true;
            }
            return;
        }
        if (node instanceof JsonArray) {
            JsonArray ja = (JsonArray) node;
            int size = ja.size();
            idx = idx < 0 ? size + idx : idx;
            if (idx >= 0 && idx < size) {
                out.node = ja.getNode(idx);
            NodeKind.requireObnt(out.node);
                out.present = true;
            }
            return;
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            idx = idx < 0 ? len + idx : idx;
            if (idx >= 0 && idx < len) {
                out.node = Array.get(node, idx);
            NodeKind.requireObnt(out.node);
                out.present = true;
            }
            return;
        }
        if (node instanceof Set) {
            if (strict) throw new NodeException("Java Set does not support indexed access");
            return;
        }

        if (!strict) {
            if (node instanceof Map || node instanceof JsonObject) return;
            if (node instanceof Optional<?>) {
                do {
                    node = ((Optional<?>) node).orElse(null);
                } while (node instanceof Optional<?>);
                _accessForGetInArray(node, idx, out, false);
                return;
            }
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = strict ? ti.externalNode.jsonType(node) : ti.externalNode.nodeKind(node).jsonType();
            if (shape == JsonType.ARRAY) {
                out.node = ti.externalNode.getInArray(node, idx);
                NodeKind.requireObnt(out.node);
                if (out.node != null) {
                    out.present = true;
                } else {
                    int size = ti.externalNode.sizeInArray(node);
                    out.present = idx >= -size && idx < size;
                }
                return;
            }
        }
        if (ti.optionalKind != null) {
            if (strict) _accessForGetInArray(Optionals.unwrap(node, ti.optionalKind), idx, out, true);
            return;
        }
        if (strict) throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Resolves settable array-child access and fills {@link Access} with node/type metadata.
     * <p>
     * Negative indexes are normalized. Indexed access follows {@link #putInArray(Object, int, Object)}
     * put semantics: existing normalized indexes are puttable, and for appendable array nodes
     * {@code idx == size} is also puttable.
     * <p>
     * If {@code idx == null}, it is treated as append-to-tail and remains puttable
     * with {@code node == null}.
     */
    public static void accessForPutInArray(Object node, Type type, Integer idx, Access out) {
        NodeKind.requireObnt(node);
        accessForPutInArray(node, type, idx, out, true);
    }

    /**
     * Resolves array-child write metadata. When {@code read} is false,
     * clears the child value without reading the element. A null index means append.
     */
    public static void accessForPutInArray(Object node, Type type, Integer idx, Access out, boolean read) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(out, "out");

        out.type = Object.class;
        out.node = null;
        out.puttable = true;
        if (node instanceof List) {
            out.type = Types.resolveTypeArgument(type, List.class, 0);
            if (idx == null) return;
            List<?> list = (List<?>) node;
            int size = list.size();
            idx = idx < 0 ? size + idx : idx;
            if (idx == size) {
                return;
            } else if (idx >= 0 && idx < size) {
                if (read) { out.node = list.get(idx); NodeKind.requireObnt(out.node); }
                return;
            }
            out.puttable = false;
            return;
        }
        if (node instanceof JsonArray) {
            if (idx == null) return;
            JsonArray ja = (JsonArray) node;
            int size = ja.size();
            idx = idx < 0 ? size + idx : idx;
            if (idx == size) {
                return;
            } else if (idx >= 0 && idx < size) {
                if (read) { out.node = ja.getNode(idx); NodeKind.requireObnt(out.node); }
                return;
            }
            out.puttable = false;
            return;
        }
        if (node.getClass().isArray()) {
            out.type = type instanceof GenericArrayType ? ((GenericArrayType) type).getGenericComponentType()
                    : node.getClass().getComponentType();
            if (idx != null) {
                int len = Array.getLength(node);
                idx = idx < 0 ? len + idx : idx;
                if (idx >= 0 && idx < len) {
                    if (read) { out.node = Array.get(node, idx); NodeKind.requireObnt(out.node); }
                    return;
                }
            }
            out.puttable = false;
            return;
        }
        if (node instanceof Set) {
            out.type = Types.resolveTypeArgument(type, Set.class, 0);
            if (idx == null) return;
            throw new NodeException("Java Set does not support indexed access");
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                out.type = ti.externalNode.childType();
                if (idx != null) {
                    int size = ti.externalNode.sizeInArray(node);
                    int pos = idx < 0 ? size + idx : idx;
                    out.puttable = pos >= 0 && pos <= size;
                    if (read && pos >= 0 && pos < size) { out.node = ti.externalNode.getInArray(node, pos); NodeKind.requireObnt(out.node); }
                }
                return;
            }
        }
        if (ti.optionalKind != null) {
            Object content = Optionals.unwrap(node, ti.optionalKind);
            Type contentType = Optionals.contentType(type, ti.optionalKind);
            if (contentType == Object.class && content != null) contentType = content.getClass();
            accessForPutInArray(content, contentType, idx, out, read);
            return;
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Creates a missing object node of the declared type, including Optional wrappers.
     */
    public static Object createObjectNode(Type type) {
        Class<?> clazz = Types.rawClazz(type);
        if (clazz == Object.class || Map.class.isAssignableFrom(clazz)) {
            return TypeRegistry.newMapContainer(clazz, 0, false);
        }
        if (clazz == JsonObject.class) {
            return new JsonObject();
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(clazz);
        if (ti.externalNode != null) {
            if (clazz == ti.externalNode.nodeType() ||
                    ti.externalNode.jsonTypeOfClass(clazz) == JsonType.OBJECT) {
                return ti.externalNode.createObjectNode(clazz);
            }
        }
        if (ti.pojoInfo != null) {
            if (ti.pojoInfo.creatorInfo == null) {
                throw new NodeException("cannot create object node without a creator: " + clazz.getName());
            }
            return ti.pojoInfo.creatorInfo.forceNewPojo();
        }
        if (ti.optionalKind != null) {
            if (ti.optionalKind != NodeKind.OPTIONAL) {
                throw new NodeException("cannot create object node inside " + ti.optionalKind);
            }
            return Optionals.wrap(createObjectNode(Optionals.contentType(type, ti.optionalKind)), ti.optionalKind);
        }
        throw new NodeException("cannot create object node of type '" + clazz + "'");
    }

    /**
     * Creates a missing array node of the declared type, including Optional wrappers.
     */
    public static Object createArrayNode(Type type) {
        Class<?> clazz = Types.rawClazz(type);
        if (clazz == Object.class || List.class.isAssignableFrom(clazz)) {
            return TypeRegistry.newListContainer(clazz, 0, false);
        }
        if (clazz == JsonArray.class) {
            return new JsonArray();
        }
        if (JsonArray.class.isAssignableFrom(clazz)) {
            PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(clazz);
            if (pi.creatorInfo == null) {
                throw new NodeException("cannot create array node without a creator: " + clazz.getName());
            }
            return pi.creatorInfo.forceNewPojo();
        }
        if (Set.class.isAssignableFrom(clazz)) {
            return TypeRegistry.newSetContainer(clazz, 0, false);
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(clazz);
        if (ti.externalNode != null) {
            if (clazz == ti.externalNode.nodeType() ||
                    ti.externalNode.jsonTypeOfClass(clazz) == JsonType.ARRAY) {
                return ti.externalNode.createArrayNode(clazz);
            }
        }
        if (ti.optionalKind != null) {
            if (ti.optionalKind != NodeKind.OPTIONAL) {
                throw new NodeException("cannot create array node inside " + ti.optionalKind);
            }
            return Optionals.wrap(createArrayNode(Optionals.contentType(type, ti.optionalKind)), ti.optionalKind);
        }
        throw new NodeException("cannot create array node of type '" + clazz + "'");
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
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        return _putInObject(node, key, value, false);
    }

    /** Writes an object member unless its parent is Java null or an empty Optional. Wrong shapes remain errors. */
    public static Object putInObjectIfParentPresent(Object node, String key, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(key, "key");
        return _putInObject(node, key, value, true);
    }

    @SuppressWarnings("unchecked")
    private static Object _putInObject(Object node, String key, Object value, boolean skipNull) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        if (node == null) {
            if (skipNull) return null;
            throw new NullPointerException("'node' must not be null");
        }
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            Object old = map.get(key);
            NodeKind.requireObnt(old);
            map.put(key, value);
            return old;
        }
        if (node instanceof JsonObject) {
            JsonObject object = (JsonObject) node;
            Object old = object.getNode(key);
            NodeKind.requireObnt(old);
            object.put(key, value);
            return old;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = ti.externalNode.jsonType(node);
            if (shape == JsonType.OBJECT) {
                Object old = ti.externalNode.getInObject(node, key);
                NodeKind.requireObnt(old);
                ti.externalNode.putInObject(node, key, value);
                return old;
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo fi = ti.pojoInfo.getPropertyNoAlias(key);
            if (fi != null) {
                if (fi.settable) {
                    fi.invokeSetter(node, value);
                    return null;
                }
                throw new NodeException("property '" + key + "' is not settable");
            } else {
                throw new NodeException("unknown field '" + key + "' in POJO '" +
                        node.getClass().getName() + "'");
            }
        }
        if (ti.optionalKind != null) {
            Object content = Optionals.unwrap(node, ti.optionalKind);
            while (content instanceof Optional<?>) content = ((Optional<?>) content).orElse(null);
            return _putInObject(content, key, value, skipNull);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
    }

    /**
     * Removes a key from an object node and returns the previous value.
     * <p>
     * Removal is supported for Map/JsonObject. POJO fields are structural and
     * cannot be removed.
     */
    @SuppressWarnings("unchecked")
    public static Object removeInObject(Object node, String key) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            Object old = map.get(key);
            NodeKind.requireObnt(old);
            map.remove(key);
            return old;
        }
        if (node instanceof JsonObject) {
            JsonObject object = (JsonObject) node;
            Object old = object.getNode(key);
            NodeKind.requireObnt(old);
            object.remove(key);
            return old;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                Object old = ti.externalNode.getInObject(node, key);
                NodeKind.requireObnt(old);
                ti.externalNode.removeInObject(node, key);
                return old;
            }
        }
        if (ti.pojoInfo != null) {
            throw new NodeException("cannot remove field '" + key + "' from POJO '" +
                    node.getClass().getName() + "'");
        }
        if (ti.optionalKind != null) {
            return removeInObject(Optionals.unwrap(node, ti.optionalKind), key);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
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
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        Asserts.notNull(key, "key");
        Asserts.notNull(computer, "computer");
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            Object old = map.get(key);
            NodeKind.requireObnt(old);
            if (old != null) return (T) old;
            T value = computer.apply(key);
            NodeKind.requireObnt(value);
            if (value != null) map.put(key, value);
            return value;
        }
        if (node instanceof JsonObject) {
            JsonObject object = (JsonObject) node;
            Object old = object.getNode(key);
            NodeKind.requireObnt(old);
            if (old != null) return (T) old;
            T value = computer.apply(key);
            NodeKind.requireObnt(value);
            if (value != null) object.put(key, value);
            return value;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.OBJECT) {
                Object old = ti.externalNode.getInObject(node, key);
                NodeKind.requireObnt(old);
                if (old != null) return (T) old;
                T newNode = computer.apply(key);
                NodeKind.requireObnt(newNode);
                if (newNode != null) ti.externalNode.putInObject(node, key, newNode);
                return newNode;
            }
        }
        if (ti.pojoInfo != null) {
            PropertyInfo propertyInfo = ti.pojoInfo.getPropertyNoAlias(key);
            if (propertyInfo != null) {
                Object old = propertyInfo.gettable ? propertyInfo.invokeGetter(node) : null;
                NodeKind.requireObnt(old);
                if (old != null) {
                    return (T) old;
                }
                T newNode = computer.apply(key);
                NodeKind.requireObnt(newNode);
                if (newNode != null) {
                    propertyInfo.invokeSetter(node, newNode);
                }
                return newNode;
            } else {
                throw new NodeException("unknown property '" + key + "' in POJO '" +
                        node.getClass().getName() + "'");
            }
        }
        if (ti.optionalKind != null) {
            return computeIfAbsentInObject(Optionals.unwrap(node, ti.optionalKind), key, computer);
        }
        throw new NodeException("expected object node, but was " + Types.name(node));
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
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(node, "node");
        return _putInArray(node, idx, value, true, false);
    }

    /** Writes an indexed element unless its parent is Java null or an empty Optional. Wrong shapes remain errors. */
    public static Object putInArrayIfParentPresent(Object node, int idx, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        return _putInArray(node, idx, value, true, true);
    }

    /**
     * Sets a value in an array node by index.
     * <p>
     * For List/JsonArray: only existing normalized indexes may be replaced.
     * For Java arrays: only in-range replacement is allowed. Negative indexes are
     * supported.
     */
    public static Object setInArray(Object node, int idx, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(node, "node");
        return _putInArray(node, idx, value, false, false);
    }

    @SuppressWarnings("unchecked")
    private static Object _putInArray(Object node, int idx, Object value, boolean allowAppend, boolean skipNull) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        if (node == null) {
            if (skipNull) return null;
            throw new NullPointerException("'node' must not be null");
        }
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            int size = list.size();
            idx = idx < 0 ? size + idx : idx;
            if (idx >= 0 && idx < size) {
                Object old = list.get(idx);
                NodeKind.requireObnt(old);
                list.set(idx, value);
                return old;
            }
            if (allowAppend && idx == size) {
                list.add(value);
                return null;
            }
            throw new NodeException("cannot set at index " + idx + " in List of size " + size);
        }
        if (node instanceof JsonArray) {
            JsonArray ja = (JsonArray) node;
            if (ja.containsIndex(idx)) {
                int normalized = idx < 0 ? ja.size() + idx : idx;
                Object old = ja.getNode(normalized);
                NodeKind.requireObnt(old);
                ja.set(idx, value);
                return old;
            }
            if (allowAppend && idx == ja.size()) {
                ja.add(value);
                return null;
            }
            throw new NodeException("cannot set at index " + idx + " in JsonArray of size " + ja.size());
        }
        if (node.getClass().isArray()) {
            int len = Array.getLength(node);
            idx = idx < 0 ? len + idx : idx;
            if (idx >= 0 && idx < len) {
                Object old = Array.get(node, idx);
                NodeKind.requireObnt(old);
                Array.set(node, idx, value);
                return old;
            }
            if (allowAppend && idx == len) {
                throw new NodeException("cannot append to a Java array");
            }
            throw new NodeException("cannot set at index " + idx + " in Java array of size " + len);
        }
        if (node instanceof Set) {
            throw new NodeException("Java Set does not support indexed access");
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = ti.externalNode.jsonType(node);
            if (shape == JsonType.ARRAY) {
                if (allowAppend && ti.externalNode.sizeInArray(node) == idx) {
                    ti.externalNode.addInArray(node, value);
                    return null;
                }
                return ti.externalNode.setInArray(node, idx, value);
            }
        }
        if (ti.optionalKind != null) {
            Object content = Optionals.unwrap(node, ti.optionalKind);
            while (content instanceof Optional<?>) content = ((Optional<?>) content).orElse(null);
            return _putInArray(content, idx, value, allowAppend, skipNull);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Appends a value to an array node.
     * <p>
     * Java arrays are fixed-size and therefore not appendable.
     */
    public static void addInArray(Object node, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(node, "node");
        _addInArray(node, value, false);
    }

    /** Appends unless the parent is Java null or an empty Optional. Wrong shapes remain errors. */
    public static void addInArrayIfParentPresent(Object node, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        _addInArray(node, value, true);
    }

    @SuppressWarnings("unchecked")
    private static void _addInArray(Object node, Object value, boolean skipNull) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        if (node == null) {
            if (skipNull) return;
            throw new NullPointerException("'node' must not be null");
        }
        if (node instanceof List) {
            ((List<Object>) node).add(value);
            return;
        }
        if (node instanceof JsonArray) {
            ((JsonArray) node).add(value);
            return;
        }
        if (node.getClass().isArray()) {
            throw new NodeException("cannot append to a Java array");
        }
        if (node instanceof Set) {
            ((Set<Object>) node).add(value);
            return;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            JsonType shape = ti.externalNode.jsonType(node);
            if (shape == JsonType.ARRAY) {
                ti.externalNode.addInArray(node, value);
                return;
            }
        }
        if (ti.optionalKind != null) {
            Object content = Optionals.unwrap(node, ti.optionalKind);
            while (content instanceof Optional<?>) content = ((Optional<?>) content).orElse(null);
            _addInArray(content, value, skipNull);
            return;
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Inserts a value at the given index of an array node.
     * <p>
     * Indexed insertion is supported by List, JsonArray and external arrays
     * that implement it. Java Set has no indexed access, and Java arrays
     * have fixed size.
     */
    @SuppressWarnings("unchecked")
    public static void addInArray(Object node, int idx, Object value) {
        NodeKind.requireObnt(node);
        NodeKind.requireObnt(value);
        Asserts.notNull(node, "node");
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            idx = idx < 0 ? list.size() + idx : idx;
            list.add(idx, value);
            return;
        }
        if (node instanceof JsonArray) {
            ((JsonArray) node).add(idx, value);
            return;
        }
        if (node.getClass().isArray()) {
            throw new NodeException("cannot insert into a Java array");
        }
        if (node instanceof Set) {
            throw new NodeException("Java Set does not support indexed access");
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                ti.externalNode.addInArray(node, idx, value);
                return;
            }
        }
        if (ti.optionalKind != null) {
            addInArray(Optionals.unwrap(node, ti.optionalKind), idx, value);
            return;
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }

    /**
     * Removes an element by index from an array node.
     * <p>
     * Negative indexes are supported for List. Java arrays and Set do not support
     * index-based removal.
     */
    @SuppressWarnings("unchecked")
    public static Object removeInArray(Object node, int idx) {
        NodeKind.requireObnt(node);
        Asserts.notNull(node, "node");
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            idx = idx < 0 ? list.size() + idx : idx;
            Object old = list.get(idx);
            NodeKind.requireObnt(old);
            list.remove(idx);
            return old;
        }
        if (node instanceof JsonArray) {
            JsonArray array = (JsonArray) node;
            int normalized = idx < 0 ? array.size() + idx : idx;
            Object old = array.getNode(normalized);
            NodeKind.requireObnt(old);
            array.remove(idx);
            return old;
        }
        if (node.getClass().isArray()) {
            throw new NodeException("cannot remove at index " + idx +
                    " from Java array of component type '" + node.getClass().getComponentType().getName() + "'");
        }
        if (node instanceof Set) {
            throw new NodeException("Java Set does not support indexed access");
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
        if (ti.externalNode != null) {
            if (ti.externalNode.jsonType(node) == JsonType.ARRAY) {
                Object old = ti.externalNode.getInArray(node, idx);
                NodeKind.requireObnt(old);
                ti.externalNode.removeInArray(node, idx);
                return old;
            }
        }
        if (ti.optionalKind != null) {
            return removeInArray(Optionals.unwrap(node, ti.optionalKind), idx);
        }
        throw new NodeException("expected array node, but was " + Types.name(node));
    }


    /*
     * --------------------------------------------------------------
     * Structural semantics and inspection
     * --------------------------------------------------------------
     */

    /**
     * Compares two values using OBNT semantics instead of Java type identity.
     * <p>
     * Object nodes are compared by gettable key/value pairs, array nodes are
     * compared by order and element values, and number value nodes are
     * compared by numeric value (not boxed type).
     */
    public static boolean equals(Object source, Object target, NodeConfig config) {
        NodeKind.requireObnt(source);
        NodeKind.requireObnt(target);
        if (source == target) return true;
        if (source instanceof Number && target instanceof Number) {
            return Numbers.compare((Number) source, (Number) target) == 0;
        }
        if (source instanceof String && target instanceof String
                || source instanceof Boolean && target instanceof Boolean) {
            return source.equals(target);
        }

        NodeKind sourceKind = NodeKind.of(source);
        NodeKind targetKind = NodeKind.of(target);
        if (sourceKind.isOptional()) {
            source = Optionals.unwrapAll(source);
            sourceKind = NodeKind.of(source);
        }
        if (targetKind.isOptional()) {
            target = Optionals.unwrapAll(target);
            targetKind = NodeKind.of(target);
        }
        if (sourceKind.isValueCodec() || targetKind.isValueCodec()) {
            Access access = new Access();
            if (sourceKind.isValueCodec()) {
                NodeMapper.toValueRaw(source, null, access, config);
                source = access.node;
                sourceKind = access.kind;
            }
            if (targetKind.isValueCodec()) {
                NodeMapper.toValueRaw(target, null, access, config);
                target = access.node;
                targetKind = access.kind;
            }
        }
        return equals(source, sourceKind, target, targetKind, config);
    }

    /**
     * Compares ValueRaw nodes using their resolved node kinds.
     * The caller must supply the result of ValueRaw conversion and its selected kind.
     * Scalar encodings compare by value; container-shaped and null encodings
     * are opaque and compare only with the same codec kind. Missing selections
     * compare only with other missing selections, independent of their carrier.
     */
    public static boolean equals(Object source, NodeKind sourceKind,
                                 Object target, NodeKind targetKind, NodeConfig config) {
        NodeKind.requireObnt(source);
        NodeKind.requireObnt(target);
        if (_isKindSensitive(source, sourceKind) || _isKindSensitive(target, targetKind)) {
            return sourceKind == targetKind
                    && _isKindSensitive(source, sourceKind)
                    && _isKindSensitive(target, targetKind)
                    && equals(source, target, config);
        }

        JsonType jtSource = sourceKind.jsonType();
        if (jtSource != targetKind.jsonType()) return false;
        if (jtSource == JsonType.UNKNOWN) {
            if (sourceKind == NodeKind.MISSING || targetKind == NodeKind.MISSING) {
                return sourceKind == targetKind;
            }
            return Objects.equals(source, target);
        }
        if (source == target || jtSource.isNull()) return true;
        if (sourceKind == targetKind && sourceKind.isExternal()) {
            ExternalNode<Object, Object> adapter = TypeRegistry.registerTypeInfo(source.getClass()).externalNode;
            if (adapter == TypeRegistry.registerTypeInfo(target.getClass()).externalNode) {
                return adapter.equals(source, target, config);
            }
        }
        switch (jtSource) {
            case NUMBER:
                Number a = NodeMapper.toNumber(source, config);
                Number b = NodeMapper.toNumber(target, config);
                return a == null || b == null ? a == b : Numbers.compare(a, b) == 0;
            case STRING:
                return Objects.equals(NodeMapper.toString(source, config), NodeMapper.toString(target, config));
            case BOOLEAN:
                return Objects.equals(NodeMapper.toBoolean(source, config), NodeMapper.toBoolean(target, config));
            case OBJECT:
                if (sizeInObject(source) != sizeInObject(target)) return false;
                if (sourceKind == NodeKind.OBJECT_POJO || sourceKind == NodeKind.OBJECT_JOJO
                        || targetKind == NodeKind.OBJECT_POJO || targetKind == NodeKind.OBJECT_JOJO) {
                    Access left = new Access();
                    Access right = new Access();
                    for (String key : keySetInObject(source)) {
                        accessForValueRawInObject(source, key, left, config);
                        accessForValueRawInObject(target, key, right, config);
                        if (!right.present || !equals(left.node, left.kind, right.node, right.kind, config)) {
                            return false;
                        }
                    }
                    return true;
                }
                return !anyMatchInObject(source, (k, subSource) -> {
                    Object subTarget = getInObject(target, k);
                    if (subTarget == null && !containsInObject(target, k)) return true;
                    return !equals(subSource, subTarget, config);
                });
            case ARRAY:
                if (sizeInArray(source) != sizeInArray(target)) return false;
                Iterator<Object> itSource = iteratorInArray(source);
                Iterator<Object> itTarget = iteratorInArray(target);
                while (itSource.hasNext() && itTarget.hasNext()) {
                    if (!equals(itSource.next(), itTarget.next(), config)) return false;
                }
                return true;
            default:
                return false;
        }
    }

    /**
     * Computes a hash code aligned with {@link #equals(Object, Object, NodeConfig)}
     * OBNT semantics. Object member order is ignored; array order is retained.
     */
    public static int hash(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) return 0;
        if (node instanceof Number) return Numbers.hash((Number) node);
        if (node instanceof String || node instanceof Boolean) return node.hashCode();

        NodeKind kind = NodeKind.of(node);
        if (kind.isOptional()) {
            node = Optionals.unwrapAll(node);
            kind = NodeKind.of(node);
        }
        if (kind.isValueCodec()) {
            Access access = new Access();
            NodeMapper.toValueRaw(node, null, access, config);
            node = access.node;
            kind = access.kind;
        }
        return hash(node, kind, config);
    }

    /** Hashes a ValueRaw node using its resolved node kind. */
    public static int hash(Object node, NodeKind kind, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (_isKindSensitive(node, kind)) {
            return 31 * kind.hashCode() + hash(node, config);
        }
        if (kind.isExternal()) {
            return TypeRegistry.registerTypeInfo(node.getClass()).externalNode.hash(node, config);
        }
        switch (kind.jsonType()) {
            case NULL:
                return 0;
            case NUMBER:
                Number number = NodeMapper.toNumber(node, config);
                return number == null ? 0 : Numbers.hash(number);
            case STRING:
                return Objects.hashCode(NodeMapper.toString(node, config));
            case BOOLEAN:
                return Objects.hashCode(NodeMapper.toBoolean(node, config));
            case OBJECT:
                if (kind == NodeKind.OBJECT_POJO || kind == NodeKind.OBJECT_JOJO) {
                    Access access = new Access();
                    int result = 1;
                    for (String key : keySetInObject(node)) {
                        accessForValueRawInObject(node, key, access, config);
                        result += 31 * key.hashCode() + hash(access.node, access.kind, config);
                    }
                    return result;
                }
                final int[] objectHash = {1};
                forEachObject(node, (k, v) ->
                        objectHash[0] += 31 * k.hashCode() + hash(v, config));
                return objectHash[0];
            case ARRAY:
                final int[] arrayHash = {1};
                forEachArray(node, (i, v) ->
                        arrayHash[0] = 31 * arrayHash[0] + hash(v, config));
                return arrayHash[0];
            case UNKNOWN:
                return kind == NodeKind.MISSING ? MISSING.hashCode() : Objects.hashCode(node);
            default:
                return 0;
        }
    }

    private static boolean _isKindSensitive(Object raw, NodeKind kind) {
        NodeKind.requireObnt(raw);
        return kind.isValueCodec() && (raw == null || kind.jsonType().isUnknown());
    }

    private static final Object NULL_ARRAY_ITEM = new Object();

    /**
     * Returns true if an array has two elements equal under OBNT JSON semantics.
     * Uses {@link #hash(Object, NodeConfig)} and {@link #equals(Object, Object, NodeConfig)} so
     * equivalent numeric values and mixed node representations compare correctly.
     */
    public static boolean hasDuplicateInArray(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        int size = sizeInArray(node);
        if (size < 2) return false;
        Iterator<Object> it = iteratorInArray(node);
        // Keep load factor <= 0.5 for inexpensive linear probing.
        int capacity = 16;
        while (capacity < (long) size * 2) {
            if (capacity == (1 << 30)) {
                throw new OutOfMemoryError("array duplicate hash table exceeds maximum capacity");
            }
            capacity <<= 1;
        }

        Object[] table = new Object[capacity];
        int[] hashes = new int[capacity];
        int mask = capacity - 1;
        while (it.hasNext()) {
            Object value = it.next();
            int hash = hash(value, config);
            int slot = (hash ^ (hash >>> 16)) & mask;
            while (true) {
                Object previous = table[slot];
                if (previous == null) {
                    table[slot] = value == null ? NULL_ARRAY_ITEM : value;
                    hashes[slot] = hash;
                    break;
                }
                if (hashes[slot] == hash && equals(previous == NULL_ARRAY_ITEM ? null : previous, value, config)) {
                    return true;
                }
                slot = (slot + 1) & mask;
            }
        }
        return false;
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
    public static String inspect(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        StringBuilder sb = new StringBuilder();
        _inspect(node, sb, false, config);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void _inspect(Object node, StringBuilder sb, boolean shapeOnly, NodeConfig config) {
        NodeKind.requireObnt(node);
        if (node == null) {
            sb.append((Object) null);
            return;
        }

        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            sb.append("{");
            int idx = 0;
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (idx++ > 0) sb.append(", ");
                sb.append(entry.getKey()).append("=");
                _inspect(entry.getValue(), sb, shapeOnly, config);
            }
            sb.append("}");
            return;
        }
        if (node instanceof List) {
            List<Object> list = (List<Object>) node;
            sb.append("[");
            int i = 0;
            for (Object v : list) {
                if (i++ > 0) sb.append(", ");
                _inspect(v, sb, shapeOnly, config);
            }
            sb.append("]");
            return;
        }

        Class<?> rawClazz = node.getClass();
        if (rawClazz == JsonObject.class) {
            JsonObject jo = (JsonObject) node;
            sb.append("J{");
            int idx = 0;
            for (Map.Entry<String, Object> entry : jo.entrySet()) {
                if (idx++ > 0) sb.append(", ");
                sb.append(entry.getKey()).append("=");
                _inspect(entry.getValue(), sb, shapeOnly, config);
            }
            sb.append("}");
            return;
        }
        if (node instanceof JsonObject) {
            JsonObject jo = (JsonObject) node;
            sb.append("@").append(node.getClass().getSimpleName()).append("{");
            PojoInfo pi = TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
            int[] idx = new int[1];
            jo.forEach((k, v) -> {
                if (idx[0]++ > 0) sb.append(", ");
                if (pi != null) {
                    PropertyInfo propertyInfo = pi.getPropertyNoAlias(k);
                    if (propertyInfo != null && propertyInfo.gettable) {
                        sb.append("*");
                    }
                }
                sb.append(k).append("=");
                _inspect(v, sb, shapeOnly, config);
            });
            sb.append("}");
            return;
        }
        if (rawClazz == JsonArray.class) {
            JsonArray ja = (JsonArray) node;
            sb.append("J[");
            for (int i = 0, len = ja.size(); i < len; i++) {
                Object v = ja.getNode(i);
                if (i > 0) sb.append(", ");
                _inspect(v, sb, shapeOnly, config);
            }
            sb.append("]");
            return;
        }
        if (node instanceof JsonArray) {
            JsonArray ja = (JsonArray) node;
            sb.append("@").append(node.getClass().getSimpleName()).append("[");
            for (int i = 0, len = ja.size(); i < len; i++) {
                Object v = ja.getNode(i);
                if (i > 0) sb.append(", ");
                _inspect(v, sb, shapeOnly, config);
            }
            sb.append("]");
            return;
        }
        if (rawClazz.isArray()) {
            int len = Array.getLength(node);
            sb.append("A[");
            for (int i = 0; i < len; i++) {
                if (i > 0) sb.append(", ");
                _inspect(Array.get(node, i), sb, shapeOnly, config);
            }
            sb.append("]");
            return;
        }
        if (node instanceof Set) {
            Set<Object> set = (Set<Object>) node;
            sb.append("S[");
            int i = 0;
            for (Object v : set) {
                if (i++ > 0) sb.append(", ");
                _inspect(v, sb, shapeOnly, config);
            }
            sb.append("]");
            return;
        }

        TypeInfo ti = TypeRegistry.registerTypeInfo(rawClazz);
        if (ti.valueSet != null) {
            Object raw = ti.requireValueInfo(config.valueFormat(rawClazz)).valueToRaw(node);
            sb.append("@").append(rawClazz.getSimpleName()).append("#");
            _inspect(raw, sb, shapeOnly, config);
            return;
        }
        if (ti.externalNode != null) {
            switch (ti.externalNode.jsonType(node)) {
                case OBJECT:
                    sb.append("@").append(node.getClass().getSimpleName()).append("{");
                    int[] idx = new int[1];
                    ti.externalNode.forEachObject(node, (k, v) -> {
                        if (idx[0]++ > 0) sb.append(", ");
                        sb.append(k).append("=");
                        _inspect(v, sb, shapeOnly, config);
                    });
                    sb.append("}");
                    return;
                case ARRAY:
                    sb.append("@").append(node.getClass().getSimpleName()).append("[");
                    ti.externalNode.forEachArray(node, (i, v) -> {
                        if (i > 0) sb.append(", ");
                        _inspect(v, sb, shapeOnly, config);
                    });
                    sb.append("]");
                    return;
                default:
                    sb.append("@").append(rawClazz.getSimpleName()).append("#");
                    sb.append(node);
                    return;
            }
        }
        if (ti.pojoInfo != null) {
            PojoInfo pi = ti.pojoInfo;
            sb.append("@").append(rawClazz.getSimpleName()).append("{");
            int idx = 0;
            for (PropertyInfo propertyInfo : pi.gettableProperties) {
                if (idx++ > 0) sb.append(", ");
                sb.append("*").append(propertyInfo.name).append("=");
                Object v = propertyInfo.invokeGetter(node);
                _inspect(v, sb, shapeOnly, config);
            }
            sb.append("}");
            return;
        }
        if (ti.optionalKind != null) {
            sb.append("@").append(rawClazz.getSimpleName()).append("(");
            _inspect(Optionals.unwrap(node, ti.optionalKind), sb, shapeOnly, config);
            sb.append(")");
            return;
        }

        if (NodeKind.of(node).isUnknown()) {
            sb.append("!");
        }

        if (shapeOnly) {
            sb.append(rawClazz.getSimpleName());
        } else {
            sb.append(node);
        }
    }

    /**
     * Returns a compact structural shape string of the given object.
     * <p>
     * The output is similar to {@link #inspect(Object, NodeConfig)}, but does not print the
     * actual value content.
     *
     * <h3>Examples</h3>
     * <pre>{@code
     * NodeWalker.shape(JsonObject.of("name", "han", "age", 18), NodeConfig.DEFAULT)
     * // => J{name=String, age=Integer}
     *
     * NodeWalker.shape(JsonArray.of("a", "b"), NodeConfig.DEFAULT)
     * // => J[String, String]
     * }</pre>
     *
     * @param node the object to inspect structurally
     * @return a compact structural shape string
     */
    public static String shape(Object node, NodeConfig config) {
        NodeKind.requireObnt(node);
        StringBuilder sb = new StringBuilder();
        _inspect(node, sb, true, config);
        return sb.toString();
    }

    /*
     * --------------------------------------------------------------
     * Walks
     * --------------------------------------------------------------
     */

    /** Traversal order relative to child nodes. */
    public enum WalkOrder { TOP_DOWN, BOTTOM_UP }
    /** Node selection mode for visitor callbacks. */
    public enum WalkTarget { ANY, CONTAINER, OBJECT, ARRAY, VALUE, STRING, NUMBER, BOOLEAN, NULL, UNKNOWN }

    /**
     * Walks an OBNT tree in top-down order and visits containers and value nodes.
     */
    public static void walk(Object container,
                            BiFunction<PathSegment, Object, Boolean> visitor) {
        NodeKind.requireObnt(container);
        walk(container, WalkTarget.ANY, WalkOrder.TOP_DOWN, -1, visitor);
    }

    /**
     * Walks an OBNT tree with full traversal controls.
     * Optional wrappers do not add a path segment or consume depth. Visitors
     * receive the stored Java value, while target matching uses its JSON shape.
     * <p>
     * {@code maxDepth < 0} means unlimited depth. Traversal starts at root path.
     * Returning {@link Boolean} stops traversal of the current branch.
     */
    public static void walk(Object container, WalkTarget target,
                            WalkOrder order, int maxDepth,
                            BiFunction<PathSegment, Object, Boolean> visitor) {
        NodeKind.requireObnt(container);
        Asserts.notNull(container, "container");
        Asserts.notNull(target, "target");
        Asserts.notNull(order, "order");
        Asserts.notNull(visitor, "visitor");
        _walk(container, PathSegment.Root.INSTANCE, visitor, target, order, maxDepth);
    }

    private static void _walk(Object node, PathSegment path,
                              BiFunction<PathSegment, Object, Boolean> visitor,
                              WalkTarget target, WalkOrder order, int remainingDepth) {
        NodeKind.requireObnt(node);
        if (remainingDepth == 0) return;

        Object storedNode = node;
        NodeKind kind = NodeKind.of(node);
        JsonType jt = kind.jsonType();
        while (jt == JsonType.UNKNOWN && kind.isOptional()) {
            node = Optionals.unwrap(node, kind);
            kind = NodeKind.of(node);
            jt = kind.jsonType();
        }
        if (jt.isObject()) {
            if (order == WalkOrder.TOP_DOWN &&
                    (target == WalkTarget.ANY || target == WalkTarget.CONTAINER || target == WalkTarget.OBJECT)) {
                if (!visitor.apply(path, storedNode)) return;
            }

            forEachObject(node, (key, subNode) -> {
                PathSegment childPath = new PathSegment.Name(path, key);
                _walk(subNode, childPath, visitor, target, order, remainingDepth - 1);
            });
            if (order == WalkOrder.BOTTOM_UP &&
                    (target == WalkTarget.ANY || target == WalkTarget.CONTAINER || target == WalkTarget.OBJECT)) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isArray()) {
            if (order == WalkOrder.TOP_DOWN &&
                    (target == WalkTarget.ANY || target == WalkTarget.CONTAINER || target == WalkTarget.ARRAY)) {
                if (!visitor.apply(path, storedNode)) return;
            }

            forEachArray(node, (idx, subNode) -> {
                PathSegment childPath = new PathSegment.Index(path, idx);
                _walk(subNode, childPath, visitor, target, order, remainingDepth - 1);
            });
            if (order == WalkOrder.BOTTOM_UP &&
                    (target == WalkTarget.ANY || target == WalkTarget.CONTAINER || target == WalkTarget.ARRAY)) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isString()) {
            if (target == WalkTarget.ANY || target == WalkTarget.VALUE || target == WalkTarget.STRING ) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isNumber()) {
            if (target == WalkTarget.ANY || target == WalkTarget.VALUE || target == WalkTarget.NUMBER ) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isBoolean()) {
            if (target == WalkTarget.ANY || target == WalkTarget.VALUE || target == WalkTarget.BOOLEAN ) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isNull()) {
            if (target == WalkTarget.ANY || target == WalkTarget.VALUE || target == WalkTarget.NULL ) {
                visitor.apply(path, storedNode);
            }
        } else if (jt.isUnknown()) {
            if (target == WalkTarget.ANY || target == WalkTarget.VALUE || target == WalkTarget.UNKNOWN ) {
                visitor.apply(path, storedNode);
            }
        }
    }

}
