package org.sjf4j.backend.jsonp.external;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.IdxPredicate;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Types;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;

/**
 * JSON-P {@link JsonValue} implementation of the external node contract.
 * Immutable JSON-P trees support reads, scalar creation and copying, but not
 * mutable container creation or writes. Existing native sources can be serialized;
 * streaming binding does not support native JSON-P target types.
 */
public final class JsonpNode implements ExternalNode<JsonValue, JsonValue> {
    @Override
    public Class<JsonValue> nodeType() {
        return JsonValue.class;
    }

    @Override
    public Class<JsonValue> childType() {
        return JsonValue.class;
    }

    @Override
    public JsonValue createValueNode(Object value) {
        if (value instanceof Boolean) return (Boolean) value ? JsonValue.TRUE : JsonValue.FALSE;
        if (value instanceof String) return Json.createValue((String) value);
        if (value instanceof BigDecimal) return Json.createValue((BigDecimal) value);
        if (value instanceof BigInteger) return Json.createValue((BigInteger) value);
        if (value instanceof Float || value instanceof Double) {
            return Json.createValue(((Number) value).doubleValue());
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
            return Json.createValue(((Number) value).intValue());
        }
        if (value instanceof Long) return Json.createValue(((Long) value).longValue());
        if (value instanceof Number) return Json.createValue(new BigDecimal(value.toString()));
        throw new NodeException("cannot create JSON-P scalar from " + Types.name(value));
    }

    @Override
    public JsonType jsonType(JsonValue node) {
        switch (_value(node).getValueType()) {
            case OBJECT: return JsonType.OBJECT;
            case ARRAY: return JsonType.ARRAY;
            case STRING: return JsonType.STRING;
            case NUMBER: return JsonType.NUMBER;
            case TRUE:
            case FALSE: return JsonType.BOOLEAN;
            case NULL: return JsonType.NULL;
            default: return JsonType.UNKNOWN;
        }
    }

    @Override
    public JsonType jsonTypeOfClass(Class<?> type) {
        if (JsonObject.class.isAssignableFrom(type)) return JsonType.OBJECT;
        if (JsonArray.class.isAssignableFrom(type)) return JsonType.ARRAY;
        if (JsonString.class.isAssignableFrom(type)) return JsonType.STRING;
        if (JsonNumber.class.isAssignableFrom(type)) return JsonType.NUMBER;
        return JsonType.UNKNOWN;
    }

    /**
     * Compares homogeneous JSON-P trees without routing each child through NodeWalker.
     * JSON-P descendants are always JsonValue instances, so NodeConfig cannot alter
     * their JSON scalar or container semantics.
     */
    @Override
    public boolean equals(JsonValue source, JsonValue target, NodeConfig config) {
        return _equals(source, target);
    }

    @Override
    public int hash(JsonValue node, NodeConfig config) {
        return _hash(node);
    }

    private static boolean _equals(JsonValue source, JsonValue target) {
        if (source == target) return true;
        JsonValue.ValueType type = _value(source).getValueType();
        if (type != _value(target).getValueType()) return false;
        switch (type) {
            case NULL:
            case TRUE:
            case FALSE:
                return true;
            case STRING:
                return ((JsonString) source).getString().equals(((JsonString) target).getString());
            case NUMBER:
                return Numbers.compare(((JsonNumber) source).bigDecimalValue(),
                        ((JsonNumber) target).bigDecimalValue()) == 0;
            case OBJECT:
                JsonObject leftObject = (JsonObject) source;
                JsonObject rightObject = (JsonObject) target;
                if (leftObject.size() != rightObject.size()) return false;
                for (Map.Entry<String, JsonValue> entry : leftObject.entrySet()) {
                    JsonValue right = rightObject.get(entry.getKey());
                    if (right == null || !_equals(entry.getValue(), right)) return false;
                }
                return true;
            case ARRAY:
                JsonArray leftArray = (JsonArray) source;
                JsonArray rightArray = (JsonArray) target;
                int size = leftArray.size();
                if (size != rightArray.size()) return false;
                for (int i = 0; i < size; i++) {
                    if (!_equals(leftArray.get(i), rightArray.get(i))) return false;
                }
                return true;
            default:
                return source.equals(target);
        }
    }

    private static int _hash(JsonValue node) {
        switch (_value(node).getValueType()) {
            case NULL:
                return 0;
            case TRUE:
                return Boolean.hashCode(true);
            case FALSE:
                return Boolean.hashCode(false);
            case STRING:
                return ((JsonString) node).getString().hashCode();
            case NUMBER:
                return Numbers.hash(((JsonNumber) node).bigDecimalValue());
            case OBJECT:
                int objectHash = 1;
                for (Map.Entry<String, JsonValue> entry : ((JsonObject) node).entrySet()) {
                    objectHash += 31 * entry.getKey().hashCode() + _hash(entry.getValue());
                }
                return objectHash;
            case ARRAY:
                JsonArray array = (JsonArray) node;
                int arrayHash = 1;
                for (int i = 0, size = array.size(); i < size; i++) {
                    arrayHash = 31 * arrayHash + _hash(array.get(i));
                }
                return arrayHash;
            default:
                return node.hashCode();
        }
    }

    @Override
    public String toString(JsonValue node) {
        JsonValue.ValueType type = _value(node).getValueType();
        if (type == JsonValue.ValueType.NULL) return null;
        if (node instanceof JsonString) return ((JsonString) node).getString();
        throw _expected("JsonString", node);
    }

    @Override
    public Number toNumber(JsonValue node) {
        if (_value(node).getValueType() == JsonValue.ValueType.NULL) return null;
        if (node instanceof JsonNumber) return ((JsonNumber) node).bigDecimalValue();
        throw _expected("JsonNumber", node);
    }

    @Override
    public Boolean toBoolean(JsonValue node) {
        JsonValue.ValueType type = _value(node).getValueType();
        if (type == JsonValue.ValueType.NULL) return null;
        if (type == JsonValue.ValueType.TRUE) return true;
        if (type == JsonValue.ValueType.FALSE) return false;
        throw _expected("JsonValue(TRUE or FALSE)", node);
    }

    @Override
    public void forEachObject(JsonValue node, BiConsumer<String, ? super JsonValue> consumer) {
        for (Map.Entry<String, JsonValue> entry : _object(node).entrySet()) {
            consumer.accept(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public boolean anyMatchObject(JsonValue node, BiPredicate<String, ? super JsonValue> predicate) {
        for (Map.Entry<String, JsonValue> entry : _object(node).entrySet()) {
            if (predicate.test(entry.getKey(), entry.getValue())) return true;
        }
        return false;
    }

    @Override
    public void forEachArray(JsonValue node, IdxConsumer<? super JsonValue> consumer) {
        JsonArray array = _array(node);
        for (int i = 0, size = array.size(); i < size; i++) {
            consumer.accept(i, array.get(i));
        }
    }

    @Override
    public boolean anyMatchInArray(JsonValue node, IdxPredicate<? super JsonValue> predicate) {
        JsonArray array = _array(node);
        for (int i = 0, size = array.size(); i < size; i++) {
            if (predicate.test(i, array.get(i))) return true;
        }
        return false;
    }

    @Override
    public int sizeInObject(JsonValue node) {
        return _object(node).size();
    }

    @Override
    public int sizeInArray(JsonValue node) {
        return _array(node).size();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Iterator<JsonValue> iteratorInArray(JsonValue node) {
        return _array(node).iterator();
    }

    @Override
    public boolean containsInObject(JsonValue node, String key) {
        return _object(node).containsKey(key);
    }

    @Override
    public Set<String> keySetInObject(JsonValue node) {
        return _object(node).keySet();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<Map.Entry<String, Object>> entrySetInObject(JsonValue node) {
        return (Set<Map.Entry<String, Object>>) (Set<?>) _object(node).entrySet();
    }

    @Override
    public JsonValue getInObject(JsonValue node, String key) {
        return _object(node).get(key);
    }

    @Override
    public JsonValue getInArray(JsonValue node, int idx) {
        JsonArray array = _array(node);
        idx = _index(idx, array.size());
        return idx >= 0 && idx < array.size() ? array.get(idx) : null;
    }

    @Override
    public JsonValue copy(JsonValue node) {
        _value(node);
        if (node instanceof JsonObject) {
            JsonObjectBuilder copy = Json.createObjectBuilder();
            for (Map.Entry<String, JsonValue> entry : ((JsonObject) node).entrySet()) {
                copy.add(entry.getKey(), entry.getValue());
            }
            return copy.build();
        }
        if (node instanceof JsonArray) {
            JsonArrayBuilder copy = Json.createArrayBuilder();
            for (JsonValue value : (JsonArray) node) {
                copy.add(value);
            }
            return copy.build();
        }
        return node;
    }

    @Override
    public JsonValue deepCopy(JsonValue node) {
        _value(node);
        return node;
    }

    private static JsonObject _object(JsonValue node) {
        _value(node);
        if (node instanceof JsonObject) return (JsonObject) node;
        throw _expected("JsonObject", node);
    }

    private static JsonArray _array(JsonValue node) {
        _value(node);
        if (node instanceof JsonArray) return (JsonArray) node;
        throw _expected("JsonArray", node);
    }

    private static JsonValue _value(JsonValue node) {
        if (node != null) return node;
        throw _expected("JsonValue", null);
    }

    private static int _index(int idx, int size) {
        return idx < 0 ? size + idx : idx;
    }

    private static NodeException _cannotConvert(JsonValue node, String target) {
        return new NodeException("cannot convert node type '" + Types.name(node) + "' to " + target);
    }

    private static NodeException _expected(String expected, Object node) {
        return new NodeException("expected " + expected + ", but was " + Types.name(node));
    }
}
