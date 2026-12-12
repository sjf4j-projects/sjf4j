package org.sjf4j.backend.jackson2;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.backend.jackson2.external.Jackson2ExternalProvider;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.patch.Patches;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Arrays;
import java.util.LinkedHashMap;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;

import static org.junit.jupiter.api.Assertions.*;

class Jackson2NodeTest {
    @Test
    void nativeEqualityAndHashRetainObntSemantics() throws Exception {
        ExternalNode<JsonNode, JsonNode> adapter = node();
        JsonNode left = MAPPER.readTree("{\"a\":[1,0,-1,true,null,\"x\"],\"b\":{\"v\":2}}");
        JsonNode right = MAPPER.readTree("{\"b\":{\"v\":2.0},\"a\":[1.0,-0.0,-1.0,true,null,\"x\"]}");
        assertTrue(adapter.equals(left, right, NodeConfig.DEFAULT));
        assertTrue(Nodes.equals(left, right));
        assertEquals(adapter.hash(left, NodeConfig.DEFAULT), adapter.hash(right, NodeConfig.DEFAULT));
        assertEquals(Nodes.hash(left), Nodes.hash(right));
        Map<String, Object> raw = new java.util.LinkedHashMap<>();
        raw.put("a", Arrays.asList(1L, 0, -1, true, null, "x"));
        raw.put("b", java.util.Collections.singletonMap("v", new BigDecimal("2.00")));
        assertTrue(Nodes.equals(left, raw));
        assertTrue(Nodes.equals(raw, right));
        assertEquals(Nodes.hash(raw), Nodes.hash(left));
        assertEquals(Nodes.hash(raw), Nodes.hash(right));
        assertTrue(Nodes.equals(Optional.of(left), right));
        assertEquals(Nodes.hash(Optional.of(left)), Nodes.hash(right));
        for (String different : new String[]{
                "{\"a\":[0,1,-1,true,null,\"x\"],\"b\":{\"v\":2}}",
                "{\"a\":[1,0,-1,true,null,\"x\"],\"c\":{\"v\":2}}",
                "{\"a\":[1,0,-1,true,null,\"x\"],\"b\":{\"v\":\"2\"}}",
                "{\"a\":[1,0,-1,true,null,\"x\"],\"b\":{\"v\":[]}}",
                "{\"a\":[1,0,-1,true,null,\"x\"],\"b\":{\"v\":3}}"}) {
            JsonNode other = MAPPER.readTree(different);
            assertFalse(adapter.equals(left, other, NodeConfig.DEFAULT));
            assertFalse(Nodes.equals(left, other));
            assertFalse(Nodes.equals(other, left));
        }
        JsonNode big = MAPPER.readTree("9007199254740993");
        JsonNode rounded = MAPPER.readTree("9007199254740992.0");
        assertFalse(Nodes.equals(big, rounded));
        assertTrue(Nodes.equals(NullNode.instance, null));
        assertEquals(Nodes.hash(null), Nodes.hash(NullNode.instance));
        assertTrue(NodeWalker.hasDuplicateInArray(
                MAPPER.readTree("[{\"v\":1},{\"v\":1.0}]"), NodeConfig.DEFAULT));
        assertFalse(NodeWalker.hasDuplicateInArray(
                MAPPER.readTree("[{\"v\":1},{\"v\":2}]"), NodeConfig.DEFAULT));
    }

    @Test
    void preservesNativeNullInStructureButNotScalarFactory() throws Exception {
        ExternalNode<JsonNode, JsonNode> adapter = node();
        assertSame(JsonNode.class, adapter.childType());
        JsonNode root = MAPPER.readTree("{\"nil\":null,\"items\":[null]}");
        JsonNode nil = adapter.getInObject(root, "nil");
        JsonNode items = adapter.getInObject(root, "items");
        assertSame(NullNode.instance, nil);
        assertTrue(JsonType.of(nil).isNull());
        assertTrue(JsonType.of(Optional.of(Optional.of(nil))).isNull());
        assertFalse(JsonType.of(root).isNull());
        assertFalse(JsonType.of(items).isNull());
        assertFalse(JsonType.of(JsonNodeFactory.instance.textNode("null")).isNull());
        assertNull(adapter.getInObject(root, "missing"));
        assertTrue(adapter.containsInObject(root, "nil"));
        assertFalse(adapter.containsInObject(root, "missing"));
        assertSame(nil, adapter.getInArray(items, -1));
        assertNull(adapter.getInArray(items, 1));
        Iterator<JsonNode> iterator = adapter.iteratorInArray(items);
        assertSame(nil, iterator.next());
        assertFalse(iterator.hasNext());
        adapter.forEachArray(items, (int index, JsonNode child) -> assertSame(nil, child));
        adapter.forEachObject(root, (String key, JsonNode child) -> assertNotNull(child));
        assertThrows(NodeException.class, () -> adapter.createValueNode(null));
        assertNull(adapter.toString(nil));
        assertNull(adapter.toNumber(nil));
        assertNull(adapter.toBoolean(nil));
        assertNull(adapter.putInObject(root, "writtenNull", null));
        assertSame(nil, adapter.getInObject(root, "writtenNull"));
        adapter.addInArray(items, null);
        assertSame(nil, adapter.getInArray(items, -1));
    }


    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void directPathAndPointerHandleExternalShapesAndNulls() throws Exception {
        ObjectNode root = object("{\"0\":null,\"-\":1,\"items\":[{\"name\":null},2]}");
        assertSame(NullNode.instance, JsonPointer.parse("/0").getNode(root));
        assertTrue(JsonPointer.parse("/0").contains(Optional.of(root)));
        assertSame(root.get("items").get(1), JsonPointer.parse("/items/1").getNode(Optional.of(Optional.of(root))));
        assertFalse(JsonPointer.parse("/items/2").contains(root));
        assertSame(root.get("-"), JsonPointer.parse("/-").getNode(root));
        assertSame(NullNode.instance, JsonPath.parse("$.items[0].name").getNode(root));
        assertNull(JsonPath.parse("$.items[1].name").getNode(root));
        assertNull(JsonPath.parse("$.items.name").getNode(root));
        assertFalse(JsonPath.parse("$.items.name").contains(root));
        assertFalse(JsonPath.parse("$[0]").contains(root));
        assertNull(JsonPath.parse("$.items[2]").getNode(root));
        assertNull(JsonPointer.parse("/items/-").getNode(root));
        assertEquals(Arrays.asList(NullNode.instance),
                JsonPath.parse("$.items[*].name").find(root, Object.class));
        assertSame(root.get("items").get(1), JsonPath.parse("$.items[-1]").getNode(Optional.of(root)));

        NodeWalker.Access access = new NodeWalker.Access();
        assertSame(NullNode.instance, NodeWalker.tryGetInObject(Optional.of(Optional.of(root)), "0"));
        assertNull(NodeWalker.tryGetInObject(root, "missing"));
        assertNull(NodeWalker.tryGetInObject(root.get("items"), "name"));
        assertNull(NodeWalker.tryGetInObject(NullNode.instance, "name"));
        assertSame(root.get("items").get(1), NodeWalker.tryGetInArray(Optional.of(root.get("items")), -1));
        assertNull(NodeWalker.tryGetInArray(root.get("items"), 99));
        assertNull(NodeWalker.tryGetInArray(root, 0));
        NodeWalker.tryAccessForGetInObject(root, "0", access);
        assertTrue(access.present);
        assertSame(NullNode.instance, access.node);
        NodeWalker.tryAccessForGetInObject(root.get("items"), "name", access);
        assertFalse(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInArray(root, 0, access);
        assertFalse(access.present);
        assertNull(access.node);
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray(root, 0, access));
    }

    @Test
    void multiNodeQueriesReuseResolvedContainersWithoutChangingSelectorOrder() throws Exception {
        ObjectNode root = object("{\"a\":1,\"items\":[{\"a\":2,\"b\":3},{\"a\":4,\"b\":5}],\"b\":6}");
        Object wrapped = Optional.of(Optional.of(root));
        assertEquals(Arrays.asList(2, 4), JsonPath.parse("$.items[*].a").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(4), JsonPath.parse("$.items[?(@.a > 2)].a").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(4, 2), JsonPath.parse("$.items[::-1].a").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(4, 2, 4), JsonPath.parse("$.items[1,0,1].a").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(6, 1, 3, 2, 5, 4),
                JsonPath.parse("$..['b','a']").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(1, 2, 4), JsonPath.parse("$..a").find(wrapped, Integer.class));
        assertEquals(Arrays.asList(4, 2), JsonPath.parse("$..[::-1].a").find(wrapped, Integer.class));
        assertSame(root.get("items").get(0), JsonPath.parse("$.items[0:1]").find(wrapped, Object.class).get(0));
    }

    @Test
    void providerReturnsNativeAdapter() {
        assertSame(JsonNode.class, new Jackson2ExternalProvider().externalNode().nodeType());
        assertEquals(JsonType.OBJECT, node().jsonTypeOfClass(ObjectNode.class));
    }

    @Test
    void putAllCopiesOuterMembersAndPreservesNativeChildren() throws Exception {
        ObjectNode source = object("{\"name\":\"han\",\"age\":18,\"nil\":null,\"child\":{}}");
        org.sjf4j.JsonObject target = new org.sjf4j.JsonObject();
        target.putAll(source);
        assertSame(source.get("child"), target.getNode("child"));
        assertSame(NullNode.instance, target.getNode("nil"));
        assertTrue(target.containsKey("nil"));
        source.put("name", "li");
        assertEquals("han", target.getString("name"));
        assertEquals(Integer.valueOf(18), target.getInt("age"));
    }

    @Test
    void nodesDispatchesToJackson2Nodes() {
        ObjectNode object = JsonNodeFactory.instance.objectNode();
        object.set("name", JsonNodeFactory.instance.textNode("value"));
        JsonNode written = JsonNodeFactory.instance.textNode("written");

        assertTrue(Nodes.keySetInObject(object).contains("name"));
        assertNull(Nodes.putInObject(object, "written", written));
        assertSame(written, object.get("written"));
        assertSame(ObjectNode.class, object.getClass());

        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        array.add(JsonNodeFactory.instance.textNode("first"));
        JsonNode last = JsonNodeFactory.instance.textNode("last");
        array.add(last);
        JsonNode appended = JsonNodeFactory.instance.textNode("appended");

        assertSame(last, Nodes.getInArray(array, -1));
        assertNull(Nodes.putInArray(array, array.size(), appended));
        assertSame(appended, array.get(2));
        assertSame(ArrayNode.class, array.getClass());
    }

    @Test
    void optionalContainersDelegateToNativeNodeReads() throws Exception {
        ObjectNode root = object("{\"nil\":null,\"items\":[1,null]}");
        Object wrapped = Optional.of(Optional.of(root));
        NodeWalker.Access access = new NodeWalker.Access();
        assertEquals(2, NodeWalker.sizeInObject(wrapped));
        assertTrue(NodeWalker.containsInObject(wrapped, "nil"));
        assertSame(NullNode.instance, NodeWalker.getInObject(wrapped, "nil"));
        NodeWalker.accessForGetInObject(wrapped, "nil", access);
        assertTrue(access.present);
        assertSame(NullNode.instance, access.node);

        Object items = Optional.of(root.get("items"));
        assertEquals(2, NodeWalker.sizeInArray(items));
        assertSame(NullNode.instance, NodeWalker.getInArray(items, -1));
        NodeWalker.accessForGetInArray(items, -1, access);
        assertTrue(access.present);
        assertSame(NullNode.instance, access.node);
        assertSame(root.get("items").get(0), NodeWalker.iteratorInArray(items).next());

        Map<String, Object> visited = new LinkedHashMap<>();
        NodeWalker.walk(wrapped, (path, value) -> {
            visited.put(path.rootedPathExpr(), value);
            return true;
        });
        assertSame(wrapped, visited.get("$"));
        assertSame(NullNode.instance, visited.get("$.nil"));
        assertSame(NullNode.instance, visited.get("$.items[1]"));
    }

    @Test
    void optionalPathQueriesPreserveNativeNodeRepresentations() throws Exception {
        ObjectNode root = object("{\"nil\":null,\"items\":[1,null]}");
        Object wrapped = Optional.of(Optional.of(root));
        assertSame(wrapped, JsonPath.parse("$").getNode(wrapped));
        assertSame(NullNode.instance, JsonPath.parse("$.nil").getNode(wrapped));
        assertTrue(JsonPath.parse("$.nil").contains(wrapped));
        assertFalse(JsonPath.parse("$.missing").contains(wrapped));
        assertEquals(Arrays.asList(root.get("items").get(0), NullNode.instance),
                JsonPath.parse("$.items[*]").find(wrapped, Object.class));
        assertEquals(Arrays.asList(1, null), JsonPath.parse("$.items[*]").find(wrapped, Integer.class));
    }

    @Test
    void optionalContainersDelegateToNativeNodeWrites() throws Exception {
        ObjectNode root = object("{\"items\":[1],\"nil\":null}");
        Object wrapped = Optional.of(Optional.of(root));
        JsonNodeFactory factory = JsonNodeFactory.instance;
        JsonNode value = factory.textNode("updated");
        assertSame(NullNode.instance, NodeWalker.putInObject(wrapped, "nil", value));
        assertSame(value, root.get("nil"));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForPutInObject(wrapped, null, "nil", access);
        assertTrue(access.puttable);
        assertSame(value, access.node);
        assertSame(value, NodeWalker.removeInObject(wrapped, "nil"));

        Object array = Optional.of(root.get("items"));
        NodeWalker.addInArray(array, value);
        assertSame(value, root.get("items").get(1));
        NodeWalker.accessForPutInArray(array, null, -1, access);
        assertTrue(access.puttable);
        assertSame(value, access.node);
        assertSame(value, NodeWalker.removeInArray(array, -1));
        assertEquals(1, root.get("items").size());
    }

    @Test
    void traversesAndExposesLiveObjectViews() throws Exception {
        ExternalNode<JsonNode, JsonNode> node = node();
        ObjectNode object = object("{\"name\":\"value\",\"drop\":false,\"items\":[true,2]}");
        assertTrue(node.anyMatchObject(object, (key, value) -> key.equals("name")));
        assertTrue(node.anyMatchInArray((ArrayNode) object.get("items"), (i, value) -> i == 1));
        assertTrue(node.replaceAllInObject(object, (key, value) ->
                key.equals("name") ? JsonNodeFactory.instance.textNode("updated") : value));
        assertTrue(node.removeIfInObject(object, (key, value) -> key.equals("drop")));

        Iterator<String> keys = node.keySetInObject(object).iterator();
        keys.next();
        keys.remove();
        Map.Entry<String, Object> entry = node.entrySetInObject(object).iterator().next();
        Object old = entry.getValue();
        assertSame(old, entry.setValue(null));
        assertSame(NullNode.instance, object.get(entry.getKey()));
        assertThrows(NodeException.class, () -> entry.setValue("invalid"));
        assertTrue(node.entrySetInObject(object).remove(entry));
        assertEquals(0, object.size());
    }

    @Test
    void supportsIndexesAccessAndMutations() throws Exception {
        ExternalNode<JsonNode, JsonNode> node = node();
        ArrayNode array = array("[\"zero\",\"one\"]");
        assertSame(array.get(1), node.getInArray(array, -1));
        assertNull(node.getInArray(array, -3));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForGetInArray(array, -1, access);
        assertTrue(access.present);
        NodeWalker.accessForPutInArray(array, array.getClass(), array.size(), access);
        assertTrue(access.puttable);
        assertNull(access.node);
        NodeWalker.accessForPutInArray(array, array.getClass(), 3, access);
        assertFalse(access.puttable);
        NodeWalker.accessForPutInArray(array, array.getClass(), null, access);
        assertTrue(access.puttable);

        assertSame(array.get(1), node.setInArray(array, -1, null));
        node.addInArray(array, null);
        node.addInArray(array, -1, JsonNodeFactory.instance.numberNode(2));
        assertSame(NullNode.instance, array.get(1));
        assertNotNull(node.removeInArray(array, -1));
        assertThrows(NodeException.class, () -> node.setInArray(array, 9, NullNode.instance));
        assertThrows(NodeException.class, () -> node.addInArray(array, 9, NullNode.instance));
        assertThrows(NodeException.class, () -> node.removeInArray(array, 9));
        assertThrows(NodeException.class, () -> node.addInArray(array, "invalid"));

        ObjectNode object = object("{\"nil\":null}");
        NodeWalker.accessForGetInObject(object, "nil", access);
        assertTrue(access.present);
        assertSame(NullNode.instance, access.node);
        NodeWalker.accessForGetInObject(object, "missing", access);
        assertFalse(access.present);
        node.putInObject(object, "value", null);
        assertSame(NullNode.instance, object.get("value"));
        assertSame(NullNode.instance, node.removeInObject(object, "value"));
    }

    @Test
    void copiesFactoriesAndJsonPathKeepNativeNodes() throws Exception {
        ObjectNode object = object("{\"child\":{}}");
        ArrayNode array = array("[[]]");
        ObjectNode objectCopy = Nodes.copy(object);
        ArrayNode arrayCopy = Nodes.copy(array);
        assertNotSame(object, objectCopy);
        assertSame(object.get("child"), objectCopy.get("child"));
        assertNotSame(array, arrayCopy);
        assertSame(array.get(0), arrayCopy.get(0));

        JsonNodeFactory exactFactory = new JsonNodeFactory(true);
        ObjectNode exactObjectCopy = Nodes.copy(exactFactory.objectNode());
        ArrayNode exactArrayCopy = Nodes.copy(exactFactory.arrayNode());
        assertEquals(new BigDecimal("1.0"),
                exactObjectCopy.numberNode(new BigDecimal("1.0")).decimalValue());
        assertEquals(new BigDecimal("1.0"),
                exactArrayCopy.numberNode(new BigDecimal("1.0")).decimalValue());

        assertTrue(Nodes.createObjectNode(JsonNode.class) instanceof ObjectNode);
        assertTrue(Nodes.createArrayNode(JsonNode.class) instanceof ArrayNode);

        JsonPath.parse("$.a.b").ensurePut(object, JsonNodeFactory.instance.textNode("value"));
        JsonPath.parse("$.items[+].value").ensurePut(object, JsonNodeFactory.instance.textNode("item"));
        assertTrue(object.get("a") instanceof ObjectNode);
        assertTrue(object.get("items") instanceof ArrayNode);
        ObjectNode nullObject = object("{\"a\":null}");
        assertThrows(NodeException.class, () -> JsonPath.parse("$.a.b").ensurePut(
                nullObject, JsonNodeFactory.instance.textNode("value")));
        assertSame(NullNode.instance, nullObject.get("a"));
        nullObject.set("value", NullNode.instance);
        assertSame(NullNode.instance, JsonPath.parse("$.value").ensurePutIfAbsent(
                nullObject, JsonNodeFactory.instance.textNode("replacement")));
        assertSame(NullNode.instance, nullObject.get("value"));
    }

    @Test
    void coreOperationsPreserveNativeJsonSemantics() throws Exception {
        ObjectNode number = JsonNodeFactory.instance.objectNode().put("value", 1);
        assertTrue(Nodes.equals(number.get("value"), 1));
        assertEquals(Nodes.hash(number.get("value")), Nodes.hash(1));

        ObjectNode source = object("{\"child\":{\"value\":1}}");
        ObjectNode copy = Sjf4j.global().deepCopy(source);
        ((ObjectNode) copy.get("child")).put("value", 2);
        assertEquals(1, source.get("child").get("value").intValue());

        ObjectNode target = object("{\"a\":1,\"b\":2}");
        Patches.merge(target, object("{\"a\":null}"));
        assertFalse(target.has("a"));
        assertEquals(2, target.get("b").intValue());
    }

    @Test
    void constructsCompleteExternalObjectFromObntWithoutIntermediateJson() {
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("city", "Beijing");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("name", "Ada");
        source.put("age", 32);
        source.put("address", address);
        source.put("items", Arrays.asList(true, 3, null));

        ObjectNode direct = (ObjectNode) NodeMapper.convert(
                source, JsonNode.class, false, NodeConfig.DEFAULT);
        assertEquals("Ada", direct.get("name").textValue());
        assertEquals(32, direct.get("age").intValue());
        assertEquals("Beijing", direct.get("address").get("city").textValue());
        assertTrue(direct.get("items").get(0).booleanValue());
        assertEquals(3, direct.get("items").get(1).intValue());
        assertSame(NullNode.instance, direct.get("items").get(2));

    }

    @Test
    void deepCopyConversionDetachesReusedNativeChildren() {
        ObjectNode child = JsonNodeFactory.instance.objectNode().put("name", "original");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("child", child);

        ObjectNode shared = (ObjectNode) NodeMapper.convert(
                source, JsonNode.class, false, NodeConfig.DEFAULT);
        ObjectNode detached = (ObjectNode) NodeMapper.convert(
                source, JsonNode.class, true, NodeConfig.DEFAULT);

        assertSame(child, shared.get("child"));
        assertNotSame(child, detached.get("child"));
        ((ObjectNode) detached.get("child")).put("name", "changed");
        assertEquals("original", child.get("name").textValue());
    }

    @SuppressWarnings("unchecked")
    private static ExternalNode<JsonNode, JsonNode> node() {
        return (ExternalNode<JsonNode, JsonNode>) ExternalRegistry.resolve(JsonNode.class);
    }

    private static ObjectNode object(String json) throws Exception { return (ObjectNode) MAPPER.readTree(json); }
    private static ArrayNode array(String json) throws Exception { return (ArrayNode) MAPPER.readTree(json); }

}
