package org.sjf4j.backend.gson.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Types;

import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/** Gson JsonElement implementation of the external node contract. */
public final class GsonNode implements ExternalNode<JsonElement, JsonElement> {
    @Override
    public Class<JsonElement> nodeType() {
        return JsonElement.class;
    }

    @Override
    public Class<JsonElement> childType() {
        return JsonElement.class;
    }

    @Override
    public JsonType jsonType(JsonElement node) {
        return _jsonType(node);
    }

    /**
     * Compares homogeneous Gson trees without routing each child through NodeWalker.
     * Gson descendants are always JsonElement values, so NodeConfig cannot alter
     * their JSON scalar or container semantics.
     */
    @Override
    public boolean equals(JsonElement source, JsonElement target, NodeConfig config) {
        return _equals(source, target);
    }

    @Override
    public int hash(JsonElement node, NodeConfig config) {
        return _hash(node);
    }

    private static boolean _equals(JsonElement source, JsonElement target) {
        if (source == target) return true;
        JsonType type = _jsonType(source);
        if (type != _jsonType(target)) return false;
        switch (type) {
            case NULL:
                return true;
            case NUMBER:
                return Numbers.compare(source.getAsJsonPrimitive().getAsNumber(),
                        target.getAsJsonPrimitive().getAsNumber()) == 0;
            case STRING:
                return source.getAsString().equals(target.getAsString());
            case BOOLEAN:
                return source.getAsBoolean() == target.getAsBoolean();
            case OBJECT:
                JsonObject leftObject = source.getAsJsonObject();
                JsonObject rightObject = target.getAsJsonObject();
                if (leftObject.size() != rightObject.size()) return false;
                for (Map.Entry<String, JsonElement> entry : leftObject.entrySet()) {
                    JsonElement right = rightObject.get(entry.getKey());
                    if (right == null || !_equals(entry.getValue(), right)) return false;
                }
                return true;
            case ARRAY:
                JsonArray leftArray = source.getAsJsonArray();
                JsonArray rightArray = target.getAsJsonArray();
                int size = leftArray.size();
                if (size != rightArray.size()) return false;
                for (int i = 0; i < size; i++) {
                    if (!_equals(leftArray.get(i), rightArray.get(i))) return false;
                }
                return true;
            default:
                return Objects.equals(source, target);
        }
    }

    private static int _hash(JsonElement node) {
        switch (_jsonType(node)) {
            case NULL:
                return 0;
            case NUMBER:
                return Numbers.hash(node.getAsJsonPrimitive().getAsNumber());
            case STRING:
                return node.getAsString().hashCode();
            case BOOLEAN:
                return Boolean.hashCode(node.getAsBoolean());
            case OBJECT:
                int objectHash = 1;
                for (Map.Entry<String, JsonElement> entry : node.getAsJsonObject().entrySet()) {
                    objectHash += 31 * entry.getKey().hashCode() + _hash(entry.getValue());
                }
                return objectHash;
            case ARRAY:
                JsonArray array = node.getAsJsonArray();
                int arrayHash = 1;
                for (int i = 0, size = array.size(); i < size; i++) {
                    arrayHash = 31 * arrayHash + _hash(array.get(i));
                }
                return arrayHash;
            default:
                return node.hashCode();
        }
    }

    private static JsonType _jsonType(JsonElement node) {
        if (node.isJsonNull()) return JsonType.NULL;
        if (node.isJsonObject()) return JsonType.OBJECT;
        if (node.isJsonArray()) return JsonType.ARRAY;
        if (node.isJsonPrimitive()) {
            JsonPrimitive value = node.getAsJsonPrimitive();
            if (value.isString()) return JsonType.STRING;
            if (value.isNumber()) return JsonType.NUMBER;
            if (value.isBoolean()) return JsonType.BOOLEAN;
        }
        return JsonType.UNKNOWN;
    }

    @Override
    public JsonType jsonTypeOfClass(Class<?> type) {
        if (JsonObject.class.isAssignableFrom(type)) return JsonType.OBJECT;
        if (JsonArray.class.isAssignableFrom(type)) return JsonType.ARRAY;
        if (JsonNull.class.isAssignableFrom(type)) return JsonType.NULL;
        return JsonType.UNKNOWN;
    }

    @Override
    public String toString(JsonElement node) {
        if (node.isJsonNull()) return null;
        if (node instanceof JsonPrimitive && ((JsonPrimitive) node).isString()) {
            return node.getAsString();
        }
        throw _expected("JsonPrimitive(String)", node);
    }

    @Override
    public Number toNumber(JsonElement node) {
        if (node.isJsonNull()) return null;
        if (node instanceof JsonPrimitive && ((JsonPrimitive) node).isNumber()) {
            return node.getAsNumber();
        }
        throw _expected("JsonPrimitive(Number)", node);
    }

    @Override
    public Boolean toBoolean(JsonElement node) {
        if (node.isJsonNull()) return null;
        if (node instanceof JsonPrimitive && ((JsonPrimitive) node).isBoolean()) {
            return node.getAsBoolean();
        }
        throw _expected("JsonPrimitive(Boolean)", node);
    }

    @Override
    public void forEachObject(JsonElement node, BiConsumer<String, ? super JsonElement> consumer) {
        for (Map.Entry<String, JsonElement> entry : _object(node).entrySet()) {
            consumer.accept(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public boolean anyMatchObject(JsonElement node, BiPredicate<String, ? super JsonElement> predicate) {
        for (Map.Entry<String, JsonElement> entry : _object(node).entrySet()) {
            if (predicate.test(entry.getKey(), entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean replaceAllInObject(JsonElement node, BiFunction<String, Object, Object> mapper) {
        boolean changed = false;
        for (Map.Entry<String, JsonElement> entry : _object(node).entrySet()) {
            JsonElement oldValue = entry.getValue();
            JsonElement newValue = _element(mapper.apply(entry.getKey(), oldValue));
            if (newValue != oldValue) {
                entry.setValue(newValue);
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public boolean removeIfInObject(JsonElement node, BiPredicate<String, ? super JsonElement> predicate) {
        return _object(node).entrySet().removeIf(entry -> predicate.test(entry.getKey(), entry.getValue()));
    }

    @Override
    public void forEachArray(JsonElement node, IdxConsumer<? super JsonElement> consumer) {
        JsonArray array = _array(node);
        for (int i = 0, size = array.size(); i < size; i++) {
            consumer.accept(i, array.get(i));
        }
    }

    @Override
    public boolean anyMatchInArray(JsonElement node, IdxPredicate<? super JsonElement> predicate) {
        JsonArray array = _array(node);
        for (int i = 0, size = array.size(); i < size; i++) {
            if (predicate.test(i, array.get(i))) return true;
        }
        return false;
    }

    @Override
    public int sizeInObject(JsonElement node) {
        return _object(node).size();
    }

    @Override
    public int sizeInArray(JsonElement node) {
        return _array(node).size();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Iterator<JsonElement> iteratorInArray(JsonElement node) {
        return _array(node).iterator();
    }

    @Override
    public boolean containsInObject(JsonElement node, String key) {
        return _object(node).get(key) != null;
    }

    @Override
    public Set<String> keySetInObject(JsonElement node) {
        return _object(node).keySet();
    }

    @Override
    public Set<Map.Entry<String, Object>> entrySetInObject(JsonElement node) {
        Set<Map.Entry<String, JsonElement>> entries = _object(node).entrySet();
        return new AbstractSet<Map.Entry<String, Object>>() {
            @Override
            public Iterator<Map.Entry<String, Object>> iterator() {
                Iterator<Map.Entry<String, JsonElement>> iterator = entries.iterator();
                return new Iterator<Map.Entry<String, Object>>() {
                    @Override
                    public boolean hasNext() {
                        return iterator.hasNext();
                    }

                    @Override
                    public Map.Entry<String, Object> next() {
                        Map.Entry<String, JsonElement> entry = iterator.next();
                        return new Map.Entry<String, Object>() {
                            @Override
                            public String getKey() {
                                return entry.getKey();
                            }

                            @Override
                            public Object getValue() {
                                return entry.getValue();
                            }

                            @Override
                            public Object setValue(Object value) {
                                return entry.setValue(_element(value));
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
                return entries.size();
            }
        };
    }

    @Override
    public JsonElement getInObject(JsonElement node, String key) {
        return _object(node).get(key);
    }

    @Override
    public JsonElement getInArray(JsonElement node, int idx) {
        JsonArray array = _array(node);
        idx = idx < 0 ? array.size() + idx : idx;
        return idx >= 0 && idx < array.size() ? array.get(idx) : null;
    }

    @Override
    public JsonElement putInObject(JsonElement node, String key, Object value) {
        JsonObject object = _object(node);
        JsonElement old = object.get(key);
        object.add(key, _element(value));
        return old;
    }

    @Override
    public JsonElement setInArray(JsonElement node, int idx, Object value) {
        JsonArray array = _array(node);
        int size = array.size();
        idx = idx < 0 ? size + idx : idx;
        if (idx < 0 || idx >= size) {
            throw new NodeException("cannot set at index " + idx + " in Gson JsonArray of size " + size);
        }
        return array.set(idx, _element(value));
    }

    @Override
    public void addInArray(JsonElement node, Object value) {
        _array(node).add(_element(value));
    }

    @Override
    public void addInArray(JsonElement node, int idx, Object value) {
        JsonArray array = _array(node);
        int size = array.size();
        idx = idx < 0 ? size + idx : idx;
        if (idx < 0 || idx > size) {
            throw new NodeException("cannot add at index " + idx + " in Gson JsonArray of size " + size);
        }

        JsonElement element = _element(value);
        array.add(element);

        // Shift existing elements right to insert at idx.
        for (int i = size; i > idx; i--) {
            array.set(i, array.get(i - 1));
        }
        if (idx < size) {
            array.set(idx, element);
        }
    }


    @Override
    public JsonElement removeInObject(JsonElement node, String key) {
        return _object(node).remove(key);
    }

    @Override
    public JsonElement removeInArray(JsonElement node, int idx) {
        JsonArray array = _array(node);
        int size = array.size();
        idx = idx < 0 ? size + idx : idx;
        if (idx < 0 || idx >= size) {
            throw new NodeException("cannot remove at index " + idx + " in Gson JsonArray of size " + size);
        }
        return array.remove(idx);
    }

    @Override
    public JsonElement copy(JsonElement node) {
        if (node instanceof JsonObject) {
            JsonObject copy = new JsonObject();
            for (Map.Entry<String, JsonElement> entry : ((JsonObject) node).entrySet()) {
                copy.add(entry.getKey(), entry.getValue());
            }
            return copy;
        }
        if (node instanceof JsonArray) {
            JsonArray array = (JsonArray) node;
            JsonArray copy = new JsonArray(array.size());
            copy.addAll(array);
            return copy;
        }
        return node;
    }

    @Override
    public JsonElement deepCopy(JsonElement node) {
        return node.deepCopy();
    }

    @Override
    public JsonElement createValueNode(Object value) {
        if (value instanceof String) return new JsonPrimitive((String) value);
        if (value instanceof Boolean) return new JsonPrimitive((Boolean) value);
        if (value instanceof Number) return new JsonPrimitive((Number) value);
        throw new NodeException("unsupported Java value for Gson node: '" + Types.name(value) + "'");
    }

    @Override
    public JsonElement createObjectNode(Class<?> clazz) {
        return new JsonObject();
    }

    @Override
    public JsonElement createArrayNode(Class<?> clazz) {
        return new JsonArray();
    }


    private static JsonObject _object(JsonElement node) {
        if (node instanceof JsonObject) return (JsonObject) node;
        throw _expected("JsonObject", node);
    }

    private static JsonArray _array(JsonElement node) {
        if (node instanceof JsonArray) return (JsonArray) node;
        throw _expected("JsonArray", node);
    }

    private static JsonElement _element(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof JsonElement) return (JsonElement) value;
        throw _expected("JsonElement or null", value);
    }

    private static NodeException _expected(String expected, Object node) {
        return new NodeException("expected " + expected + ", but was " + Types.name(node));
    }
}
