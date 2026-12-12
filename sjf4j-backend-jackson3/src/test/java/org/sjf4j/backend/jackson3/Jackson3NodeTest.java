package org.sjf4j.backend.jackson3;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.NodeConfig;
import org.sjf4j.backend.jackson3.external.Jackson3ExternalProvider;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.ValueNode;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class Jackson3NodeTest {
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
    void numericPointerTokensDistinguishObjectKeysAndArrayIndexes() throws Exception {
        ObjectNode root = object("{\"0\":[{\"01\":null},2]}");
        Object wrapped = Optional.of(Optional.of(root));
        JsonPointer nil = JsonPointer.parse("/0/0/01");
        assertTrue(nil.contains(wrapped));
        assertSame(NullNode.instance, nil.getNode(wrapped));
        assertSame(root.get("0").get(1), JsonPointer.parse("/0/1").getNode(wrapped));
        assertFalse(JsonPointer.parse("/0/0/1").contains(wrapped));
        assertFalse(JsonPath.parse("$[0]").contains(wrapped));
        assertNull(JsonPath.parse("$[0]").getNode(wrapped));
        assertTrue(JsonPath.parse("$[0]").find(wrapped, Object.class).isEmpty());
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.tryAccessForGetInArray(root, 0, access);
        assertFalse(access.present);
        assertNull(access.node);
    }

    @Test
    void multiNodeQueriesPreserveSelectorOrderAndNativeNodes() throws Exception {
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
        assertSame(JsonNode.class, new Jackson3ExternalProvider().externalNode().nodeType());
        assertEquals(JsonType.OBJECT, node().jsonTypeOfClass(ObjectNode.class));
    }

    @Test
    void nodesDispatchesToJackson3Nodes() {
        ObjectNode object = JsonNodeFactory.instance.objectNode();
        object.set("name", JsonNodeFactory.instance.stringNode("value"));
        JsonNode written = JsonNodeFactory.instance.stringNode("written");

        assertTrue(Nodes.keySetInObject(object).contains("name"));
        assertNull(Nodes.putInObject(object, "written", written));
        assertSame(written, object.get("written"));
        assertSame(ObjectNode.class, object.getClass());

        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        array.add(JsonNodeFactory.instance.stringNode("first"));
        JsonNode last = JsonNodeFactory.instance.stringNode("last");
        array.add(last);
        JsonNode appended = JsonNodeFactory.instance.stringNode("appended");

        assertSame(last, Nodes.getInArray(array, -1));
        assertNull(Nodes.putInArray(array, array.size(), appended));
        assertSame(appended, array.get(2));
        assertSame(ArrayNode.class, array.getClass());
    }

    @Test
    void traversesAndExposesLiveObjectViews() throws Exception {
        ExternalNode<JsonNode, JsonNode> node = node();
        ObjectNode object = object("{\"name\":\"value\",\"drop\":false,\"items\":[true,2]}");
        assertTrue(node.anyMatchObject(object, (key, value) -> key.equals("name")));
        assertTrue(node.anyMatchInArray((ArrayNode) object.get("items"), (i, value) -> i == 1));
        assertTrue(node.replaceAllInObject(object, (key, value) ->
                key.equals("name") ? JsonNodeFactory.instance.stringNode("updated") : value));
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

        ExactBigDecimalFactory objectFactory = new ExactBigDecimalFactory();
        ExactBigDecimalFactory arrayFactory = new ExactBigDecimalFactory();
        ObjectNode exactObjectCopy = Nodes.copy(objectFactory.objectNode());
        ArrayNode exactArrayCopy = Nodes.copy(arrayFactory.arrayNode());
        assertEquals(new BigDecimal("1.0"),
                exactObjectCopy.numberNode(new BigDecimal("1.0")).decimalValue());
        assertEquals(new BigDecimal("1.0"),
                exactArrayCopy.numberNode(new BigDecimal("1.0")).decimalValue());
        assertTrue(objectFactory.used);
        assertTrue(arrayFactory.used);

        assertTrue(Nodes.createObjectNode(JsonNode.class) instanceof ObjectNode);
        assertTrue(Nodes.createArrayNode(JsonNode.class) instanceof ArrayNode);

        JsonPath.parse("$.a.b").ensurePut(object, JsonNodeFactory.instance.stringNode("value"));
        JsonPath.parse("$.items[+].value").ensurePut(object, JsonNodeFactory.instance.stringNode("item"));
        assertTrue(object.get("a") instanceof ObjectNode);
        assertTrue(object.get("items") instanceof ArrayNode);
        ObjectNode nullObject = object("{\"a\":null}");
        assertThrows(NodeException.class, () -> JsonPath.parse("$.a.b").ensurePut(
                nullObject, JsonNodeFactory.instance.stringNode("value")));
        assertSame(NullNode.instance, nullObject.get("a"));
        nullObject.set("value", NullNode.instance);
        assertSame(NullNode.instance, JsonPath.parse("$.value").ensurePutIfAbsent(
                nullObject, JsonNodeFactory.instance.stringNode("replacement")));
        assertSame(NullNode.instance, nullObject.get("value"));
    }

    @Test
    void writesJackson3NodesThroughJsonPath() {
        ObjectNode object = JsonNodeFactory.instance.objectNode();
        object.set("0", JsonNodeFactory.instance.stringNode("zero"));
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        array.add(JsonNodeFactory.instance.stringNode("a"));

        assertEquals("zero", ((JsonNode) JsonPath.parse("/0").ensurePutIfAbsent(
                object, JsonNodeFactory.instance.stringNode("ignored"))).stringValue());
        assertEquals("zero", JsonPath.parse("/0").getString(object));
        assertEquals("zero", ((JsonNode) JsonPath.parse("/0").replace(
                object, JsonNodeFactory.instance.stringNode("one"))).stringValue());
        assertEquals("one", JsonPath.parse("/0").getString(object));
        assertEquals("one", ((JsonNode) JsonPath.parse("/0").removeIfPresent(object)).stringValue());
        JsonPath.parse("/0").add(object, JsonNodeFactory.instance.stringNode("again"));
        assertEquals("again", JsonPath.parse("/0").getString(object));
        JsonPath.parse("/missing/name").ensurePut(object, JsonNodeFactory.instance.stringNode("created"));
        assertEquals("created", object.get("missing").get("name").stringValue());

        assertEquals("a", ((JsonNode) JsonPath.parse("/0").ensurePutIfAbsent(
                array, JsonNodeFactory.instance.stringNode("ignored"))).stringValue());
        assertEquals("a", ((JsonNode) JsonPath.parse("/0").replace(
                array, JsonNodeFactory.instance.stringNode("b"))).stringValue());
        JsonPath.parse("/1").add(array, JsonNodeFactory.instance.stringNode("c"));
        assertEquals("c", JsonPath.parse("/1").getString(array));
        JsonPath.parse("/-/name").ensurePut(array, JsonNodeFactory.instance.stringNode("created"));
        assertEquals("created", array.get(2).get("name").stringValue());
    }

    @SuppressWarnings("unchecked")
    private static ExternalNode<JsonNode, JsonNode> node() {
        return (ExternalNode<JsonNode, JsonNode>) ExternalRegistry.resolve(JsonNode.class);
    }

    private static ObjectNode object(String json) throws Exception { return (ObjectNode) MAPPER.readTree(json); }
    private static ArrayNode array(String json) throws Exception { return (ArrayNode) MAPPER.readTree(json); }


    private static final class ExactBigDecimalFactory extends JsonNodeFactory {
        boolean used;

        @Override
        public ValueNode numberNode(BigDecimal value) {
            used = true;
            return DecimalNode.valueOf(value);
        }
    }
}
