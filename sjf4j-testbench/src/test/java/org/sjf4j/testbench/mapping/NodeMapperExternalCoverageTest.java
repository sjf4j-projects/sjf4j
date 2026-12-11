package org.sjf4j.testbench.mapping;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import jakarta.json.Json;
import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.TypeReference;
import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.PathSupport;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs in testbench because its JaCoCo report aggregates instrumented core
 * executions, whereas individual backend test executions are not included.
 */
@SuppressWarnings("unchecked")
class NodeMapperExternalCoverageTest {

    @Test
    void projectsExternalValuesWithoutTraversingContainers() {
        com.fasterxml.jackson.databind.node.ObjectNode jackson2 =
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        jackson2.put("text", "x").put("n", 7).put("b", true).putNull("nil");
        jackson2.putArray("array").add(1);
        Object jackson3 = NodeMapper.convert(jackson2, tools.jackson.databind.JsonNode.class,
                false, NodeConfig.DEFAULT);
        for (Object node : new Object[]{
                JsonParser.parseString("{\"text\":\"x\",\"n\":7,\"b\":true,\"nil\":null,\"array\":[1]}"),
                jackson2, jackson3
        }) {
            assertNull(NodeWalker.valueRawInObject(node, "absent", NodeConfig.DEFAULT));
            assertSame(node, NodeMapper.toValueRaw(node, NodeConfig.DEFAULT));
            Object array = NodeWalker.getInObject(node, "array");
            assertSame(array, NodeWalker.valueRawInObject(node, "array", NodeConfig.DEFAULT));
            assertSame(array, NodeMapper.toValueRaw(array, NodeConfig.DEFAULT));
            NodeWalker.Access access = new NodeWalker.Access();
            for (String name : new String[]{"text", "n", "b", "nil"}) {
                Object nativeValue = NodeWalker.getInObject(node, name);
                NodeKind kind = NodeKind.of(nativeValue);
                assertSame(nativeValue, NodeMapper.toValueRaw(nativeValue, NodeConfig.DEFAULT));
                assertSame(nativeValue, NodeWalker.valueRawInObject(node, name, NodeConfig.DEFAULT));
                NodeWalker.accessForValueRawInObject(node, name, access, NodeConfig.DEFAULT);
                assertTrue(access.present);
                assertSame(nativeValue, access.node);
                assertEquals(kind, access.kind);
                NodeWalker.tryAccessForValueRawInObject(node, name, access, NodeConfig.DEFAULT);
                assertTrue(access.present);
                assertSame(nativeValue, access.node);
                assertEquals(kind, access.kind);
                assertSame(nativeValue, PathSupport.valueRaw(node, new String[]{name}, 0, access));
                assertSame(nativeValue, NodeMapper.toValueRaw(nativeValue, null, access, NodeConfig.DEFAULT));
                assertSame(nativeValue, NodeMapper.toValueRaw(java.util.Optional.of(nativeValue), null, access, NodeConfig.DEFAULT));
                assertSame(nativeValue, PathSupport.valueRaw(
                        java.util.Collections.singletonMap("value", nativeValue),
                        new String[]{"value"}, 0, access));
            }
            NodeWalker.tryAccessForValueRawInObject(node, "absent", access, NodeConfig.DEFAULT);
            assertFalse(access.present);
            assertNull(access.node);
            assertEquals(NodeKind.MISSING, access.kind);
            NodeWalker.accessForValueRawInObject(node, "array", access, NodeConfig.DEFAULT);
            assertTrue(access.present);
            assertSame(array, access.node);
            assertEquals(NodeKind.ARRAY_EXTERNAL, access.kind);
            NodeWalker.tryAccessForValueRawInObject(java.util.Optional.of(node), "array", access, NodeConfig.DEFAULT);
            assertTrue(access.present);
            assertSame(array, access.node);
            assertEquals(NodeKind.ARRAY_EXTERNAL, access.kind);
            NodeWalker.tryAccessForValueRawInObject(array, "absent", access, NodeConfig.DEFAULT);
            assertFalse(access.present);
            assertNull(access.node);
            assertEquals(NodeKind.MISSING, access.kind);
            assertThrows(org.sjf4j.exception.NodeException.class,
                    () -> NodeWalker.accessForValueRawInObject(array, "absent", access, NodeConfig.DEFAULT));
            NodeWalker.accessForValueRawInObject(node, "absent", access, NodeConfig.DEFAULT);
            assertFalse(access.present);
            assertNull(access.node);
            assertEquals(NodeKind.MISSING, access.kind);
            Object element = NodeWalker.getInArray(array, 0);
            NodeWalker.tryAccessForGetInArray(array, 0, access);
            NodeMapper.toValueRaw(access.node, null, access, NodeConfig.DEFAULT);
            assertTrue(access.present);
            assertSame(element, access.node);
            assertEquals(NodeKind.VALUE_NUMBER_EXTERNAL, access.kind);
            assertSame(element, PathSupport.valueRaw(array, new Object[]{0}, 0, access));

            // Scalar consumers still provide the JSON semantics of native values.
            assertEquals("x", org.sjf4j.Nodes.toString(NodeWalker.valueRawInObject(node, "text", NodeConfig.DEFAULT)));
            assertEquals(7, org.sjf4j.Nodes.toNumber(NodeWalker.valueRawInObject(node, "n", NodeConfig.DEFAULT)).intValue());
            assertEquals(true, org.sjf4j.Nodes.toBoolean(NodeWalker.valueRawInObject(node, "b", NodeConfig.DEFAULT)));
            assertTrue(org.sjf4j.Nodes.equals(null, NodeWalker.valueRawInObject(node, "nil", NodeConfig.DEFAULT)));
            assertEquals(java.util.Collections.singletonList(node),
                    org.sjf4j.path.JsonPath.parse("$[?(@.nil == null)]").find(java.util.Collections.singletonList(node), Object.class));
            assertEquals(java.util.Collections.emptyList(),
                    org.sjf4j.path.JsonPath.parse("$[?(@.absent == null)]").find(java.util.Collections.singletonList(node), Object.class));
        }
        assertSame(JsonNull.INSTANCE, NodeMapper.toValueRaw(JsonNull.INSTANCE, NodeConfig.DEFAULT));
        Object jsonp = Json.createValue("x");
        assertSame(jsonp, NodeMapper.toValueRaw(jsonp, NodeConfig.DEFAULT));
    }

    @Test
    void convertsTopLevelNodeValueRawAndHandlesNullRawInFramework() {
        com.fasterxml.jackson.databind.JsonNode text = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(new Encoded("encoded"),
                        com.fasterxml.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertEquals("encoded", text.textValue());

        tools.jackson.databind.JsonNode nullValue = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(new Encoded(null),
                        tools.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertNull(nullValue);

        JsonElement gson = (JsonElement) NodeMapper.convert(
                new Encoded("gson"), JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals("gson", gson.getAsString());
    }

    @Test
    void createsExternalScalarNodesWithStrictRootAndNestedNullSemantics() {
        assertNull(NodeMapper.convert(null,
                com.fasterxml.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(null,
                tools.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(null, JsonElement.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(null, jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));

        com.fasterxml.jackson.databind.JsonNode j2 = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert("text", com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals("text", j2.textValue());
        assertTrue(((com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(true, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT)).booleanValue());
        assertEquals(7, ((com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(7, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT)).intValue());
        assertEquals("A", ((com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert('A', com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT)).textValue());
        assertEquals("READY", ((com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(State.READY, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT)).textValue());

        tools.jackson.databind.JsonNode j3 = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(new BigDecimal("0.00120"), tools.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals(0, new BigDecimal("0.00120").compareTo(j3.decimalValue()));

        assertEquals("x", ((JsonElement) NodeMapper.convert(
                "x", JsonElement.class, false, NodeConfig.DEFAULT)).getAsString());
        assertTrue(((JsonElement) NodeMapper.convert(false, JsonElement.class, false, NodeConfig.DEFAULT))
                .getAsJsonPrimitive().isBoolean());
        assertThrows(BindingException.class, () -> NodeMapper.convert("string",
                com.fasterxml.jackson.databind.node.ObjectNode.class, false, NodeConfig.DEFAULT));

        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("nothing", null);
        nested.put("values", Arrays.asList(null, true));
        com.fasterxml.jackson.databind.JsonNode tree = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(nested, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertTrue(tree.get("nothing").isNull());
        assertTrue(tree.get("values").get(0).isNull());
        assertTrue(tree.get("values").get(1).booleanValue());
    }

    @Test
    void buildsExternalObjectTreesFromMapJsonObjectPojoAndJojo() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("items", Arrays.asList(1, null, "three"));
        map.put("active", true);
        com.fasterxml.jackson.databind.JsonNode j2 = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(map, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals(3, j2.get("items").size());
        assertTrue(j2.get("items").get(1).isNull());

        JsonObject dynamic = JsonObject.of("name", "Ada", "null", null);
        tools.jackson.databind.JsonNode j3 = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(dynamic, tools.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertEquals("Ada", j3.get("name").stringValue());
        assertTrue(j3.get("null").isNull());

        Profile pojo = profile();
        JsonElement gson = (JsonElement) NodeMapper.convert(
                pojo, JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals("Ada", gson.getAsJsonObject().get("name").getAsString());
        assertEquals("READY", gson.getAsJsonObject().get("state").getAsString());
        assertEquals("codec", gson.getAsJsonObject().get("code").getAsString());
        assertTrue(gson.getAsJsonObject().get("nullable").isJsonNull());

        DynamicPojo jojo = new DynamicPojo();
        jojo.name = "static";
        jojo.put("extra", JsonArray.of(1, 2));
        com.fasterxml.jackson.databind.JsonNode nativeJojo = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(jojo, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals("static", nativeJojo.get("name").textValue());
        assertEquals(2, nativeJojo.get("extra").size());
    }

    @Test
    void buildsExternalArraysFromAllSupportedJavaSequenceShapes() {
        com.fasterxml.jackson.databind.JsonNode list = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(Arrays.asList("a", null, 2),
                        com.fasterxml.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertTrue(list.isArray());
        assertTrue(list.get(1).isNull());

        com.fasterxml.jackson.databind.JsonNode jsonArray = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(JsonArray.of("a", 2),
                        com.fasterxml.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertEquals(2, jsonArray.size());

        tools.jackson.databind.JsonNode primitiveArray = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(new int[]{1, 2, 3}, tools.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals(3, primitiveArray.size());
        assertEquals(3, primitiveArray.get(2).intValue());

        JsonElement set = (JsonElement) NodeMapper.convert(
                new LinkedHashSet<>(Arrays.asList("a", "b")), JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals("a", set.getAsJsonArray().get(0).getAsString());
        assertEquals("b", set.getAsJsonArray().get(1).getAsString());
    }

    @Test
    void readsNativeScalarAndNullNodesAsJavaScalarsAndRawValues() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        assertEquals("text", NodeMapper.convert(
                mapper.getNodeFactory().textNode("text"), String.class, false, NodeConfig.DEFAULT));
        assertEquals(12, NodeMapper.convert(
                mapper.getNodeFactory().numberNode(12), Integer.class, false, NodeConfig.DEFAULT));
        assertEquals(true, NodeMapper.convert(
                mapper.getNodeFactory().booleanNode(true), Boolean.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(com.fasterxml.jackson.databind.node.NullNode.instance,
                String.class, false, NodeConfig.DEFAULT));

        assertEquals("text", NodeMapper.convertToRaw(mapper.getNodeFactory().textNode("text"), NodeConfig.DEFAULT));
        assertEquals(12, ((Number) NodeMapper.convertToRaw(
                mapper.getNodeFactory().numberNode(12), NodeConfig.DEFAULT)).intValue());
        assertEquals(true, NodeMapper.convertToRaw(
                mapper.getNodeFactory().booleanNode(true), NodeConfig.DEFAULT));
        assertNull(NodeMapper.convertToRaw(com.fasterxml.jackson.databind.node.NullNode.instance,
                NodeConfig.DEFAULT));

        assertEquals("value", NodeMapper.convert(
                JsonParser.parseString("\"value\""), String.class, false, NodeConfig.DEFAULT));
        assertEquals(42, ((Number) NodeMapper.convert(
                JsonParser.parseString("42"), Number.class, false, NodeConfig.DEFAULT)).intValue());
        assertEquals(false, NodeMapper.convert(
                JsonParser.parseString("false"), Boolean.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(JsonNull.INSTANCE, String.class, false, NodeConfig.DEFAULT));
    }

    @Test
    void readsExternalObjectAndArrayIntoTypedPojoCreatorAndStandardContainers() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode nativePojo = mapper.createObjectNode()
                .put("name", "Ada").put("state", "READY").put("code", "raw")
                .set("scores", mapper.createArrayNode().add(3).add(5));
        Profile profile = (Profile) NodeMapper.convert(nativePojo, Profile.class, false, NodeConfig.DEFAULT);
        assertEquals("Ada", profile.name);
        assertEquals(State.READY, profile.state);
        assertEquals("raw", profile.code.raw);
        assertEquals(Arrays.asList(3, 5), profile.scores);

        com.fasterxml.jackson.databind.JsonNode nativeCreator = mapper.createObjectNode()
                .put("code", "value").put("age", 21);
        Immutable fromCreator = (Immutable) NodeMapper.convert(
                nativeCreator, Immutable.class, false, NodeConfig.DEFAULT);
        assertEquals("value", fromCreator.code.raw);
        assertEquals(21, fromCreator.age);

        com.fasterxml.jackson.databind.JsonNode array = mapper.createArrayNode()
                .add(mapper.createObjectNode().put("code", "a").put("age", 1))
                .add(mapper.createObjectNode().put("code", "b").put("age", 2));

        List<Immutable> typed = (List<Immutable>) NodeMapper.convert(
                array, new TypeReference<List<Immutable>>() {}.getType(), false, NodeConfig.DEFAULT);
        assertEquals(2, typed.size());
        assertEquals("b", typed.get(1).code.raw);

        Immutable[] typedArray = (Immutable[]) NodeMapper.convert(
                array, Immutable[].class, false, NodeConfig.DEFAULT);
        assertEquals(1, typedArray[0].age);

        JsonArray sjfArray = (JsonArray) NodeMapper.convert(array, JsonArray.class, false, NodeConfig.DEFAULT);
        assertEquals("a", ((Map<?, ?>) sjfArray.getNode(0)).get("code"));
        assertEquals(2, ((List<?>) NodeMapper.convert(array, List.class, false, NodeConfig.DEFAULT)).size());
        assertEquals(2, ((LinkedHashSet<?>) NodeMapper.convert(
                mapper.createArrayNode().add(1).add(2), LinkedHashSet.class, false, NodeConfig.DEFAULT)).size());

        JsonObject sjfObject = (JsonObject) NodeMapper.convert(
                nativePojo, JsonObject.class, false, NodeConfig.DEFAULT);
        assertEquals("Ada", sjfObject.get("name"));
        Map<String, Object> rawMap = (Map<String, Object>) NodeMapper.convert(
                nativePojo, Map.class, false, NodeConfig.DEFAULT);
        assertEquals(Arrays.asList(3, 5), rawMap.get("scores"));
        assertTrue(rawMap.get("scores") instanceof List);
    }

    @Test
    void convertsNativeExternalArraysWithoutIndexedSourceAdapters() {
        Object[] sources = {
                new com.fasterxml.jackson.databind.ObjectMapper()
                        .createArrayNode().add(1).addNull().add(3),
                JsonParser.parseString("[1,null,3]")
        };
        TypeReference<List<Integer>> listType = new TypeReference<List<Integer>>() {};
        TypeReference<java.util.Set<Integer>> setType = new TypeReference<java.util.Set<Integer>>() {};

        for (Object source : sources) {
            List<Integer> list = (List<Integer>) NodeMapper.convert(
                    source, listType.getType(), false, NodeConfig.DEFAULT);
            assertEquals(Arrays.asList(1, null, 3), list);

            JsonArray jsonArray = (JsonArray) NodeMapper.convert(source, JsonArray.class, false, NodeConfig.DEFAULT);
            assertEquals(3, jsonArray.size());
            assertEquals(1, ((Number) jsonArray.getNode(0)).intValue());
            assertNull(jsonArray.getNode(1));
            assertEquals(3, ((Number) jsonArray.getNode(2)).intValue());

            Integer[] array = (Integer[]) NodeMapper.convert(
                    source, Integer[].class, false, NodeConfig.DEFAULT);
            assertArrayEquals(new Integer[]{1, null, 3}, array);

            java.util.Set<Integer> set = (java.util.Set<Integer>) NodeMapper.convert(
                    source, setType.getType(), false, NodeConfig.DEFAULT);
            assertEquals(new LinkedHashSet<>(Arrays.asList(1, null, 3)), set);
        }
    }

    @Test
    void readsNativeOneOfAndReportsInvalidNestedScalarPaths() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode nativeDog =
                mapper.createObjectNode().put("kind", "dog").put("name", "Rex");
        Pet pet = (Pet) NodeMapper.convert(nativeDog, Pet.class, false, NodeConfig.DEFAULT);
        assertEquals("Rex", assertInstanceOf(Dog.class, pet).name);

        BindingException invalid = assertThrows(BindingException.class, () ->
                NodeMapper.convert(mapper.createArrayNode().add(1).add(true),
                        new TypeReference<List<Integer>>() {}.getType(), false, NodeConfig.DEFAULT));
        assertTrue(invalid.getMessage().contains("$[1]"));
    }

    @Test
    void convertsNativeTreesAcrossBackendsIncludingScalarNullAndArrays() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode source = mapper.createObjectNode()
                .put("title", "x").put("flag", true).put("amount", new BigDecimal("12.50"))
                .set("array", mapper.createArrayNode().add(1).addNull().add("three"));
        JsonElement gson = (JsonElement) NodeMapper.convert(source, JsonElement.class, false, NodeConfig.DEFAULT);
        tools.jackson.databind.JsonNode j3 = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(gson, tools.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);
        assertEquals("x", j3.get("title").stringValue());
        assertTrue(j3.get("flag").booleanValue());
        assertTrue(j3.get("array").get(1).isNull());

        JsonElement scalar = (JsonElement) NodeMapper.convert(
                mapper.getNodeFactory().numberNode(9), JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals(9, scalar.getAsInt());
        assertTrue(((JsonElement) NodeMapper.convert(
                mapper.getNodeFactory().booleanNode(true), JsonElement.class,
                false, NodeConfig.DEFAULT)).getAsBoolean());
        assertEquals("a", ((JsonElement) NodeMapper.convert(
                mapper.getNodeFactory().textNode("a"), JsonElement.class, false, NodeConfig.DEFAULT)).getAsString());
        assertNull(NodeMapper.convert(
                com.fasterxml.jackson.databind.node.NullNode.instance,
                JsonElement.class, false, NodeConfig.DEFAULT));

        JsonElement gsonArray = (JsonElement) NodeMapper.convert(
                mapper.createArrayNode().add(1).add(2), JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals(2, gsonArray.getAsJsonArray().size());

        tools.jackson.databind.JsonNode fromGsonNull = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(JsonNull.INSTANCE, tools.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertNull(fromGsonNull);
        assertSame(JsonNull.INSTANCE, NodeMapper.convert(JsonNull.INSTANCE,
                JsonElement.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(null, JsonElement.class, false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(JsonNull.INSTANCE, com.google.gson.JsonObject.class,
                false, NodeConfig.DEFAULT));
        assertNull(NodeMapper.convert(com.fasterxml.jackson.databind.node.NullNode.instance,
                com.fasterxml.jackson.databind.node.ObjectNode.class, false, NodeConfig.DEFAULT));
    }

    @Test
    void preservesOrCopiesNativeSubtreesDependingOnDeepCopy() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode child = mapper.createObjectNode().put("n", 1);
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("child", child);
        com.fasterxml.jackson.databind.JsonNode retained = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(source, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        com.fasterxml.jackson.databind.JsonNode copied = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(source, com.fasterxml.jackson.databind.JsonNode.class,
                        true, NodeConfig.DEFAULT);
        assertSame(child, retained.get("child"));
        assertNotSame(child, copied.get("child"));
        assertSame(child, NodeMapper.convert(child,
                com.fasterxml.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT));
        assertNotSame(child, NodeMapper.convert(child,
                com.fasterxml.jackson.databind.JsonNode.class, true, NodeConfig.DEFAULT));

        // NodeMapper owns external array construction. Mutable
        // native children must retain the same shallow/deep-copy distinction.
        com.fasterxml.jackson.databind.JsonNode retainedArray = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(Arrays.asList(child), com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        com.fasterxml.jackson.databind.JsonNode copiedArray = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(Arrays.asList(child), com.fasterxml.jackson.databind.JsonNode.class,
                        true, NodeConfig.DEFAULT);
        assertSame(child, retainedArray.get(0));
        assertNotSame(child, copiedArray.get(0));

        JsonElement gsonChild = JsonParser.parseString("{\"n\":1}");
        JsonElement gsonRetained = (JsonElement) NodeMapper.convert(
                Arrays.asList(gsonChild), JsonElement.class, false, NodeConfig.DEFAULT);
        JsonElement gsonCopied = (JsonElement) NodeMapper.convert(
                Arrays.asList(gsonChild), JsonElement.class, true, NodeConfig.DEFAULT);
        assertSame(gsonChild, gsonRetained.getAsJsonArray().get(0));
        assertNotSame(gsonChild, gsonCopied.getAsJsonArray().get(0));
    }

    @Test
    void convertsFromJsonpAndPreservesStandardMapListPrecedence() {
        jakarta.json.JsonObject source = Json.createObjectBuilder()
                .add("name", "Ada")
                .add("flag", true)
                .add("items", Json.createArrayBuilder().add("x").addNull())
                .build();
        // Map/List-first conversion preserves assignable sources when no copy
        // is requested. Explicit raw conversion is the detached JSON-compatible path.
        Map<String, Object> javaMap = (Map<String, Object>) NodeMapper.convert(
                source, Map.class, false, NodeConfig.DEFAULT);
        assertSame(source, javaMap);
        Map<String, Object> rawMap = (Map<String, Object>)
                NodeMapper.convertToRaw(source, NodeConfig.DEFAULT);
        assertFalse(rawMap instanceof jakarta.json.JsonValue);
        assertEquals(Arrays.asList("x", null), rawMap.get("items"));

        com.fasterxml.jackson.databind.JsonNode j2 = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(source, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals("x", j2.get("items").get(0).textValue());

        jakarta.json.JsonArray arr = Json.createArrayBuilder().add(1).addNull().build();
        List<Object> javaList = (List<Object>) NodeMapper.convert(arr, List.class, false, NodeConfig.DEFAULT);
        assertSame(arr, javaList);
        List<Object> rawList = (List<Object>)
                NodeMapper.convertToRaw(arr, NodeConfig.DEFAULT);
        assertEquals(2, rawList.size());
        assertEquals(1, ((Number) rawList.get(0)).intValue());
        assertNull(rawList.get(1));
        assertNull(NodeMapper.convert(null, jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));
        assertThrows(BindingException.class, () ->
                NodeMapper.convert(Arrays.asList(1, 2), jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));
        jakarta.json.JsonValue nativeString = (jakarta.json.JsonValue) NodeMapper.convert(
                "value", jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT);
        assertEquals("value", ((jakarta.json.JsonString) nativeString).getString());
        assertThrows(BindingException.class, () ->
                NodeMapper.convert(j2, jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));
    }

    @Test
    void rawConversionExpandsNativeTreesAndDetachesNestedCollections() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode source = mapper.createObjectNode()
                .set("a", mapper.createArrayNode().add(mapper.createObjectNode().put("b", 1)));
        Map<String, Object> raw = (Map<String, Object>) NodeMapper.convertToRaw(source, NodeConfig.DEFAULT);
        List<Object> list = (List<Object>) raw.get("a");
        assertEquals(1, ((Number) ((Map<?, ?>) list.get(0)).get("b")).intValue());
        list.add("mutated");
        assertEquals(1, source.get("a").size());

        assertEquals(Arrays.asList(1, 2), NodeMapper.convertToRaw(
                mapper.createArrayNode().add(1).add(2), NodeConfig.DEFAULT));
        assertEquals(Arrays.asList(1, 2), NodeMapper.convertToRaw(
                new int[]{1, 2}, NodeConfig.DEFAULT));
        assertEquals("READY", NodeMapper.convertToRaw(State.READY, NodeConfig.DEFAULT));
        assertEquals("raw", NodeMapper.convertToRaw(new Encoded("raw"), NodeConfig.DEFAULT));
    }

    private static Profile profile() {
        Profile pojo = new Profile();
        pojo.name = "Ada";
        pojo.state = State.READY;
        pojo.code = new Encoded("codec");
        pojo.scores = Arrays.asList(3, 5);
        return pojo;
    }

    enum State { READY }

    @NodeValue
    static class Encoded {
        final String raw;
        Encoded(String raw) { this.raw = raw; }
        @ValueToRaw String encode() { return raw; }
        @RawToValue static Encoded decode(String raw) { return new Encoded(raw); }
    }

    static class Profile {
        public String name;
        public State state;
        public Encoded code;
        public List<Integer> scores;
        public Object nullable;
    }

    static class DynamicPojo extends JsonObject {
        public String name;
    }

    static class Immutable {
        public final Encoded code;
        public final int age;
        @NodeCreator
        public Immutable(@NodeProperty("code") Encoded code, @NodeProperty("age") int age) {
            this.code = code;
            this.age = age;
        }
    }

    @OneOf(discriminatorKey = "kind", cases = {
            @OneOfCase(type = Dog.class, when = "dog")
    })
    interface Pet {}
    static class Dog implements Pet {
        public String kind;
        public String name;
    }
}
