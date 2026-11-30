package org.sjf4j.backend.jsonp;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.Nodes;
import org.sjf4j.NodeKind;
import org.sjf4j.JsonType;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.TypeReference;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonpExternalMappingTest {
    @Test
    void nativeNullScalarsFollowNodesNullSemantics() {
        assertNull(Nodes.toChar(JsonValue.NULL));
        assertNull(Nodes.asChar(JsonValue.NULL));
        assertNull(Nodes.toEnum(JsonValue.NULL, Thread.State.class));
        assertNull(Nodes.asEnum(JsonValue.NULL, Thread.State.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void mapsJsonpObjectsWithoutImplicitlyUnwrappingObjectTypedChildren() {
        JsonObject nativeObject = Json.createObjectBuilder()
                .add("a", 1)
                .add("names", Json.createArrayBuilder().add("x").addNull())
                .build();

        Map<String, Object> map = (Map<String, Object>) NodeMapper.convert(
                nativeObject, new TypeReference<Map<String, Object>>() {}.getType(), false, NodeConfig.DEFAULT);

        // The parameterized Map is reconstructed, but Object-typed children
        // retain their native JSON-P values in non-copy conversion mode.
        assertNotSame(nativeObject, map);
        assertEquals(1, ((JsonNumber) map.get("a")).intValue());
        JsonArray names = (JsonArray) map.get("names");
        assertSame(nativeObject.get("names"), names);
        assertEquals("x", ((JsonString) names.get(0)).getString());
        assertSame(JsonValue.NULL, names.get(1));

        // Explicit raw conversion recursively converts native scalars and null.
        Map<String, Object> raw = (Map<String, Object>)
                NodeMapper.convertToRaw(nativeObject, NodeConfig.DEFAULT);
        assertNotSame(nativeObject, raw);
        assertEquals(1, ((Number) raw.get("a")).intValue());
        assertEquals(Arrays.asList("x", null), raw.get("names"));
    }

    @Test
    void rejectsImmutableContainerCreationButSupportsScalars() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("name", "Ada");
        source.put("items", Arrays.asList(1, null));
        for (boolean deepCopy : new boolean[]{false, true}) {
            assertThrows(BindingException.class, () ->
                    NodeMapper.convert(source, JsonValue.class, deepCopy, NodeConfig.DEFAULT));
            assertThrows(BindingException.class, () ->
                    NodeMapper.convert(source, JsonObject.class, deepCopy, NodeConfig.DEFAULT));
            for (Object sequence : new Object[]{
                    Arrays.asList(1, 2), org.sjf4j.JsonArray.of(1, 2),
                    new int[]{1, 2}, new Integer[]{1, null},
                    new LinkedHashSet<>(Arrays.asList(1, 2))}) {
                assertThrows(BindingException.class, () ->
                        NodeMapper.convert(sequence, JsonValue.class, deepCopy, NodeConfig.DEFAULT));
                assertThrows(BindingException.class, () ->
                        NodeMapper.convert(sequence, JsonArray.class, deepCopy, NodeConfig.DEFAULT));
            }
            assertThrows(BindingException.class, () ->
                    NodeMapper.convert(new Profile(), JsonValue.class, deepCopy, NodeConfig.DEFAULT));
            assertThrows(BindingException.class, () ->
                    NodeMapper.convert(org.sjf4j.JsonObject.of("name", "Ada"),
                            JsonValue.class, deepCopy, NodeConfig.DEFAULT));
        }
        assertThrows(BindingException.class, () -> Nodes.to(source, JsonObject.class));
        assertThrows(BindingException.class, () -> Nodes.to(Arrays.asList(1, null), JsonArray.class));
        assertNull(NodeMapper.convert(null, JsonValue.class, false, NodeConfig.DEFAULT));
        assertInstanceOf(JsonString.class, NodeMapper.convert("x", JsonString.class, false, NodeConfig.DEFAULT));
        assertEquals(7, ((JsonNumber) NodeMapper.convert(7, JsonNumber.class, false, NodeConfig.DEFAULT)).intValue());
        assertEquals(new BigDecimal("0.00120"), ((JsonNumber)
                NodeMapper.convert(new BigDecimal("0.00120"), JsonValue.class, false, NodeConfig.DEFAULT)).bigDecimalValue());
        assertEquals(new BigInteger("123456789012345678901234567890"), ((JsonNumber)
                NodeMapper.convert(new BigInteger("123456789012345678901234567890"),
                        JsonValue.class, false, NodeConfig.DEFAULT)).bigIntegerValue());
        assertEquals("root", ((JsonString) NodeMapper.convert(new Encoded("root"),
                JsonValue.class, false, NodeConfig.DEFAULT)).getString());
        assertThrows(BindingException.class, () ->
                NodeMapper.convert("not an object", JsonObject.class, false, NodeConfig.DEFAULT));
    }

    @Test
    void jsonpContainersFollowJavaMapListPrecedence() {
        JsonObject source = Json.createObjectBuilder()
                .add("nested", Json.createArrayBuilder().add(1).addNull()).build();
        JsonArray nativeArray = source.getJsonArray("nested");

        // All classifiers and accessors treat JSON-P Map/List implementations
        // as ordinary Java containers before considering an external adapter.
        assertEquals(NodeKind.OBJECT_MAP, NodeKind.of(source));
        assertEquals(NodeKind.ARRAY_LIST, NodeKind.of(nativeArray));
        assertEquals(JsonType.OBJECT, JsonType.of(source));
        assertEquals(JsonType.ARRAY, JsonType.of(nativeArray));
        assertEquals(NodeKind.OBJECT_MAP,
                TypeRegistry.registerTypeInfo(source.getClass()).containerInfo.kind);
        assertEquals(NodeKind.ARRAY_LIST,
                TypeRegistry.registerTypeInfo(nativeArray.getClass()).containerInfo.kind);
        assertEquals(1, Nodes.sizeInObject(source));
        assertEquals(2, Nodes.sizeInArray(nativeArray));

        // Assignable targets preserve identity without deep copying.
        assertSame(source, NodeMapper.convert(source, JsonValue.class, false, NodeConfig.DEFAULT));
        assertSame(source, NodeMapper.convert(source, JsonObject.class, false, NodeConfig.DEFAULT));
        assertSame(nativeArray, NodeMapper.convert(nativeArray, JsonArray.class, false, NodeConfig.DEFAULT));

        // The cached native adapter supplies copy support without changing
        // the container's NodeKind or Java Map/List read semantics.
        assertNotNull(TypeRegistry.registerTypeInfo(JsonObject.class).containerInfo.externalNode);
        assertNotNull(TypeRegistry.registerTypeInfo(JsonArray.class).containerInfo.externalNode);
        assertSame(source, NodeMapper.convert(source, JsonValue.class, true, NodeConfig.DEFAULT));
        assertSame(source, NodeMapper.convert(source, JsonObject.class, true, NodeConfig.DEFAULT));
        assertSame(nativeArray, NodeMapper.convert(nativeArray, JsonArray.class, true, NodeConfig.DEFAULT));
        JsonObject shallowObject = Nodes.copy(source);
        JsonArray shallowArray = Nodes.copy(nativeArray);
        assertNotSame(source, shallowObject);
        assertNotSame(nativeArray, shallowArray);
        assertEquals(source, shallowObject);
        assertEquals(nativeArray, shallowArray);
        assertSame(source.get("nested"), shallowObject.get("nested"));
    }

    @NodeValue
    static class Encoded {
        final String value;
        Encoded(String value) { this.value = value; }
        @ValueToRaw String encode() { return value; }
        @RawToValue static Encoded decode(String raw) { return new Encoded(raw); }
    }

    static class Profile {
        public String name;
        public Encoded code;
        public List<String> items;
    }

    @SuppressWarnings("unchecked")
    @Test
    void reusesJsonpMapAndListViewsWhenTargetIsAssignable() {
        JsonObject nativeObject = Json.createObjectBuilder()
                .add("a", 1)
                .add("items", Json.createArrayBuilder().addNull().add("x"))
                .build();

        // Map/List-first, no deep copy: preserve the source instance.
        Map<String, Object> map = (Map<String, Object>)
                NodeMapper.convert(nativeObject, Map.class, false, NodeConfig.DEFAULT);
        assertSame(nativeObject, map);
        assertEquals(1, ((JsonNumber) map.get("a")).intValue());
        assertSame(nativeObject.get("items"), map.get("items"));

        JsonArray nativeArray = Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("id", 1))
                .addNull().build();
        List<?> list = (List<?>) NodeMapper.convert(nativeArray, List.class, false, NodeConfig.DEFAULT);
        assertSame(nativeArray, list);
        assertEquals(1, ((JsonNumber) ((JsonObject) list.get(0)).get("id")).intValue());
        assertSame(JsonValue.NULL, list.get(1));

        // Detached raw values are an explicit separate operation.
        Map<String, Object> rawMap = (Map<String, Object>)
                NodeMapper.convertToRaw(nativeObject, NodeConfig.DEFAULT);
        assertFalse(rawMap instanceof JsonValue);
        assertEquals(1, ((Number) rawMap.get("a")).intValue());
        assertEquals(Arrays.asList(null, "x"), rawMap.get("items"));

        List<?> rawList = (List<?>) NodeMapper.convertToRaw(nativeArray, NodeConfig.DEFAULT);
        assertFalse(rawList instanceof JsonValue);
        assertEquals(1, ((Number) ((Map<?, ?>) rawList.get(0)).get("id")).intValue());
        assertNull(rawList.get(1));
    }
}
