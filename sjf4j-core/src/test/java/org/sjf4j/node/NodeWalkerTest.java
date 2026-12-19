package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.exception.NodeException;
import org.sjf4j.fixture.PojoPersonFixture.Person;
import org.sjf4j.path.PathSyntax;
import org.sjf4j.path.JsonPath;
import org.sjf4j.util.Types;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.sjf4j.fixture.PojoPersonFixture.JSON_DATA;

class NodeWalkerTest {

    @Test
    void atomicValuesAreNotTraversable() {
        Object atomic = new BoundValue("atomic");
        assertTrue(JsonPath.parse("$.*").find(atomic, Object.class).isEmpty());
        assertTrue(JsonPath.parse("$..raw").find(atomic, Object.class).isEmpty());
    }

    @Test
    void tolerantValueReadsCollapseAbsenceWithoutUnwrappingStoredChildren() {
        Optional<String> stored = Optional.empty();
        Map<String, Object> object = new HashMap<>();
        object.put("value", stored);
        object.put("nil", null);
        assertSame(stored, NodeWalker.tryGetInObject(Optional.of(Optional.of(object)), "value"));
        assertNull(NodeWalker.tryGetInObject(object, "nil"));
        assertNull(NodeWalker.tryGetInObject(object, "missing"));
        assertNull(NodeWalker.tryGetInObject(null, "value"));
        assertNull(NodeWalker.tryGetInObject(Optional.of(Optional.empty()), "value"));
        assertNull(NodeWalker.tryGetInObject(OptionalInt.of(1), "value"));
        assertNull(NodeWalker.tryGetInObject(new JsonArray(), "value"));
        assertNull(NodeWalker.tryGetInObject(new BoundValue("atomic"), "raw"));
        assertEquals("visible", NodeWalker.tryGetInObject(new ReadWriteBean(), "readOnly"));
        assertNull(NodeWalker.tryGetInObject(new ReadWriteBean(), "writeOnly"));
        DynamicObject dynamic = new DynamicObject();
        dynamic.put("dynamic", stored);
        assertSame(stored, NodeWalker.tryGetInObject(dynamic, "dynamic"));
        assertNull(NodeWalker.tryGetInObject(dynamic, "missing"));
        assertNull(NodeWalker.tryGetInArray(dynamic, 0));
        assertNull(NodeWalker.tryGetInObject(Optional.of(OptionalInt.of(3)), "value"));
        JsonObject json = new JsonObject();
        json.put("value", stored);
        assertSame(stored, NodeWalker.tryGetInObject(json, "value"));

        List<Object> list = Arrays.asList(null, stored);
        assertSame(stored, NodeWalker.tryGetInArray(Optional.of(Optional.of(list)), -1));
        assertNull(NodeWalker.tryGetInArray(list, 0));
        assertNull(NodeWalker.tryGetInArray(list, -3));
        assertNull(NodeWalker.tryGetInArray(list, 2));
        assertEquals(2, NodeWalker.tryGetInArray(new int[]{1, 2}, -1));
        assertNull(NodeWalker.tryGetInArray(new int[]{1, 2}, 2));
        JsonArray array = new JsonArray();
        array.add(stored);
        assertSame(stored, NodeWalker.tryGetInArray(array, -1));
        assertNull(NodeWalker.tryGetInArray(null, 0));
        assertNull(NodeWalker.tryGetInArray(Optional.empty(), 0));
        assertNull(NodeWalker.tryGetInArray(Optional.of(new LinkedHashSet<>(list)), 0));
        assertNull(NodeWalker.tryGetInArray(object, 0));
        assertNull(NodeWalker.tryGetInArray(json, 0));
        assertNull(NodeWalker.tryGetInArray(OptionalLong.of(1), 0));
        assertThrows(NodeException.class, () -> NodeWalker.getInObject("scalar", "value"));
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(new LinkedHashSet<>(list), 0));
    }

    @Test
    void tolerantAccessUnwrapsOnlyTheOwnerAndPreservesStoredWrappers() {
        NodeWalker.Access access = new NodeWalker.Access();
        Map<String, Object> object = new HashMap<>();
        Optional<String> stored = Optional.empty();
        object.put("0", stored);
        Object wrapped = Optional.of(Optional.of(object));
        NodeWalker.tryAccessForGetInObject(wrapped, "0", access);
        assertTrue(access.present);
        assertSame(stored, access.node);
        NodeWalker.tryAccessForGetInArray(wrapped, 0, access);
        assertFalse(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInArray(Optional.of(Optional.of(Arrays.asList(stored))), 0, access);
        assertTrue(access.present);
        assertSame(stored, access.node);
        NodeWalker.tryAccessForGetInObject(Optional.of(Optional.empty()), "0", access);
        assertFalse(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInArray(Optional.of(OptionalInt.of(3)), 0, access);
        assertFalse(access.present);
        assertNull(access.node);
    }

    @Test
    void tolerantDirectAccessPreservesPresenceAndStrictErrors() {
        NodeWalker.Access access = new NodeWalker.Access();
        Map<String, Object> object = new HashMap<>();
        object.put("0", null);
        object.put("-", Optional.empty());
        Object wrapped = Optional.of(Optional.of(object));
        NodeWalker.tryAccessForGetInObject(wrapped, "0", access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInObject(wrapped, "-", access);
        assertTrue(access.present);
        assertSame(object.get("-"), access.node);
        NodeWalker.tryAccessForGetInArray(wrapped, 0, access);
        assertFalse(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInObject(OptionalInt.of(3), "0", access);
        assertFalse(access.present);
        NodeWalker.tryAccessForGetInObject(Optional.empty(), "0", access);
        assertFalse(access.present);
        NodeWalker.tryAccessForGetInArray(Arrays.asList(1, null), -1, access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInArray(new int[]{1, 2}, 2, access);
        assertFalse(access.present);
        NodeWalker.tryAccessForGetInObject(Arrays.asList(1), "0", access);
        assertFalse(access.present);
        NodeWalker.tryAccessForGetInObject(new BoundValue("atomic"), "raw", access);
        assertFalse(access.present);
        NodeWalker.tryAccessForGetInObject(new ReadWriteBean(), "readOnly", access);
        assertTrue(access.present);
        assertEquals("visible", access.node);
        NodeWalker.tryAccessForGetInObject(new ReadWriteBean(), "writeOnly", access);
        assertFalse(access.present);
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray(object, 0, access));
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInObject("scalar", "x", access));
        NodeWalker.tryAccessForGetInArray(new LinkedHashSet<>(), 0, access);
        assertFalse(access.present);
        assertNull(access.node);
        NodeWalker.tryAccessForGetInArray(Optional.of(new LinkedHashSet<>(Arrays.asList(1, 2))), -1, access);
        assertFalse(access.present);
        assertNull(access.node);
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray(new LinkedHashSet<>(), 0, access));
    }

    @Test
    void jojoDynamicMemberRemainsReadableWhenDeclaredPropertyIsWriteOnly() {
        for (Object value : Arrays.asList("visible", null, Optional.empty())) {
            Map<String, Object> members = new LinkedHashMap<>();
            members.put("writeOnly", value);
            WriteOnlyJojo jojo = new WriteOnlyJojo(members);
            assertTrue(jojo.containsKey("writeOnly"));
            assertSame(value, jojo.getNode("writeOnly"));
            assertTrue(NodeWalker.containsInObject(jojo, "writeOnly"));
            assertSame(value, NodeWalker.getInObject(jojo, "writeOnly"));
            assertSame(value, NodeWalker.tryGetInObject(Optional.of(jojo), "writeOnly"));

            NodeWalker.Access access = new NodeWalker.Access();
            NodeWalker.accessForGetInObject(jojo, "writeOnly", access);
            assertTrue(access.present);
            assertSame(value, access.node);
            NodeWalker.tryAccessForGetInObject(Optional.of(jojo), "writeOnly", access);
            assertTrue(access.present);
            assertSame(value, access.node);

            org.sjf4j.path.TravAccess trav = new org.sjf4j.path.TravAccess();
            assertTrue(trav.bind(jojo).isObject());
            trav.accessInObject("writeOnly");
            assertTrue(trav.present);
            assertSame(value, trav.node);
            assertTrue(JsonPath.parse("$.writeOnly").contains(jojo));
        }
        WriteOnlyJojo absent = new WriteOnlyJojo(new LinkedHashMap<>());
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.tryAccessForGetInObject(absent, "writeOnly", access);
        assertFalse(access.present);
        assertNull(access.node);
        assertFalse(JsonPath.parse("$.writeOnly").contains(absent));
    }

    @Test
    public void walksObjectValues() {
        JsonObject jo = JsonObject.fromJson("{\"a\":1,\"b\":{\"c\":2,\"d\":[3,4]},\"e\":\"test\"}");
        
        List<String> paths = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        
        NodeWalker.walk(jo, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1, (ps, value) -> {
            paths.add(PathSyntax.rootedPathExpr(ps));
            values.add(value);
            return true;
        });
        
        assertFalse(paths.isEmpty());
        assertFalse(paths.contains("$"));
        assertTrue(paths.contains("$.a"));
        assertFalse(paths.contains("$.b"));
        assertTrue(paths.contains("$.b.c"));
        assertTrue(paths.contains("$.b.d[0]"));
        assertTrue(paths.contains("$.b.d[1]"));
        assertTrue(paths.contains("$.e"));
        
        assertEquals(paths.size(), values.size());
    }

    @Test
    public void walksContainersBottomUp() {
        JsonObject jo = JsonObject.fromJson("{\"a\":1,\"b\":{\"c\":2}}");
        
        List<String> containerPaths = new ArrayList<>();
        
        NodeWalker.walk(jo, NodeWalker.WalkTarget.CONTAINER, NodeWalker.WalkOrder.BOTTOM_UP, -1,
                (ps, container) -> {
            containerPaths.add(ps.rootedPathExpr());
            assertNotNull(container);
            return true;
        });
        
        assertTrue(containerPaths.contains("$"));
        assertTrue(containerPaths.contains("$.b"));
    }

    @Test
    public void walksNestedArrays() {
        JsonArray ja = JsonArray.fromJson("[1,2,[3,4],{\"a\":5}]");
        
        AtomicInteger count = new AtomicInteger(0);
        List<String> paths = new ArrayList<>();
        
        NodeWalker.walk(ja, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (ps, value) -> {
            paths.add(PathSyntax.rootedPathExpr(ps));
            count.incrementAndGet();
            return true;
        });
        
        assertTrue(count.get() > 0);
        assertFalse(paths.contains("$"));
        assertTrue(paths.contains("$[0]"));
        assertTrue(paths.contains("$[1]"));
        assertFalse(paths.contains("$[2]"));
        assertTrue(paths.contains("$[2][0]"));
        assertTrue(paths.contains("$[2][1]"));
        assertTrue(paths.contains("$[3].a"));
    }

    @Test
    public void walksMaps() {
        Map<String, Object> map = new HashMap<>();
        map.put("a", 1);
        Map<String, Object> nested = new HashMap<>();
        nested.put("b", 2);
        map.put("nested", nested);
        
        List<String> paths = new ArrayList<>();
        NodeWalker.walk(map, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1, (ps, value) -> {
            paths.add(PathSyntax.rootedPathExpr(ps));
            return true;
        });
        
        assertTrue(paths.contains("$.a"));
        assertTrue(paths.contains("$.nested.b"));
    }

    @Test
    public void walksLists() {
        List<Object> list = new ArrayList<>();
        list.add(1);
        list.add(2);
        List<Object> nested = new ArrayList<>();
        nested.add(3);
        list.add(nested);
        
        List<String> paths = new ArrayList<>();
        NodeWalker.walk(list, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1, (ps, value) -> {
            paths.add(PathSyntax.rootedPathExpr(ps));
            return true;
        });
        
        assertTrue(paths.contains("$[0]"));
        assertTrue(paths.contains("$[1]"));
        assertTrue(paths.contains("$[2][0]"));
    }

    @Test
    void linkedListVisitsIndexesAndShortCircuits() {
        List<Object> list = new LinkedList<Object>(Arrays.asList("first", null, "last")) {
            @Override
            public Object get(int index) {
                throw new AssertionError("indexed read on sequential list");
            }
        };
        List<String> entries = new ArrayList<>();
        NodeWalker.forEachArray(list, (index, value) -> entries.add(index + ":" + value));
        assertEquals(Arrays.asList("0:first", "1:null", "2:last"), entries);

        entries.clear();
        assertTrue(NodeWalker.anyMatchInArray(list, (index, value) -> {
            entries.add(index + ":" + value);
            return index == 1;
        }));
        assertEquals(Arrays.asList("0:first", "1:null"), entries);
        assertEquals(Arrays.asList("$[0]", "$[1]", "$[2]"),
                walkPaths(list, NodeWalker.WalkTarget.VALUE, -1));
    }

    @Test
    public void walksPrimitiveArrays() {
        int[] array = {1, 2, 3};
        
        List<String> paths = new ArrayList<>();
        NodeWalker.walk(array, (ps, value) -> {
            paths.add(PathSyntax.rootedPathExpr(ps));
            return true;
        });
        
        assertTrue(paths.contains("$[0]"));
        assertTrue(paths.contains("$[1]"));
        assertTrue(paths.contains("$[2]"));
    }

    @Test
    public void walksPrimitiveValues() {
        AtomicInteger count = new AtomicInteger(0);
        
        NodeWalker.walk("test", (ps, value) -> {
            count.incrementAndGet();
            assertEquals("test", value);
            return true;
        });
        
        assertEquals(1, count.get());
    }

    @Test
    public void walksNestedStructures() {
        JsonObject jo = JsonObject.fromJson("{\n" +
                "  \"users\": [\n" +
                "    {\"name\": \"Alice\", \"age\": 25},\n" +
                "    {\"name\": \"Bob\", \"age\": 30}\n" +
                "  ],\n" +
                "  \"metadata\": {\n" +
                "    \"count\": 2,\n" +
                "    \"tags\": [\"active\", \"verified\"]\n" +
                "  }\n" +
                "}");
        
        AtomicInteger count = new AtomicInteger(0);
        NodeWalker.walk(jo, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1, (ps, value) -> {
            count.incrementAndGet();
            return true;
        });
        assertEquals(7, count.get());
    }


    @Test
    public void walksPojosInConfiguredOrder() {
        Person person = Sjf4j.global().fromJson(JSON_DATA, Person.class);

        List<String> values1 = new ArrayList<>();
        NodeWalker.walk(person, NodeWalker.WalkTarget.VALUE, NodeWalker.WalkOrder.TOP_DOWN, -1, (ps, node) -> {
            values1.add(ps.rootedPathExpr());
            return true;
        });
        assertTrue(values1.contains("$.babies[1].name"));

        List<String> values2 = new ArrayList<>();
        NodeWalker.walk(person, NodeWalker.WalkTarget.ANY, NodeWalker.WalkOrder.BOTTOM_UP, -1, (ps, node) -> {
            values2.add(PathSyntax.rootedPathExpr(ps));
            return true;
        });
        assertEquals(16, values2.size());
        assertEquals("$.name", values2.get(0));
        assertEquals("$", values2.get(15));
    }

    @Test
    void walkTargetsSelectOnlyMatchingShapes() {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("text", "s");
        tree.put("number", 3);
        tree.put("boolean", true);
        tree.put("null", null);
        tree.put("unknown", new BoundValue("raw"));
        tree.put("array", Arrays.asList("nested"));

        assertEquals(Arrays.asList("$", "$.array"), walkPaths(tree, NodeWalker.WalkTarget.CONTAINER, -1));
        assertEquals(Arrays.asList("$"), walkPaths(tree, NodeWalker.WalkTarget.OBJECT, -1));
        assertEquals(Arrays.asList("$.array"), walkPaths(tree, NodeWalker.WalkTarget.ARRAY, -1));
        assertEquals(Arrays.asList("$.text", "$.unknown", "$.array[0]"), walkPaths(tree, NodeWalker.WalkTarget.STRING, -1));
        assertEquals(Arrays.asList("$.number"), walkPaths(tree, NodeWalker.WalkTarget.NUMBER, -1));
        assertEquals(Arrays.asList("$.boolean"), walkPaths(tree, NodeWalker.WalkTarget.BOOLEAN, -1));
        assertEquals(Arrays.asList("$.null"), walkPaths(tree, NodeWalker.WalkTarget.NULL, -1));
        assertTrue(walkPaths(tree, NodeWalker.WalkTarget.UNKNOWN, -1).isEmpty());
        assertEquals(Arrays.asList("$.text", "$.number", "$.boolean", "$.null", "$.unknown", "$.array[0]"),
                walkPaths(tree, NodeWalker.WalkTarget.VALUE, -1));
    }

    @Test
    void walkDepthAndTopDownPruningRespectBranches() {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("skip", Arrays.asList(1, 2));
        tree.put("keep", JsonObject.of("child", 3));

        assertTrue(walkPaths(tree, NodeWalker.WalkTarget.ANY, 0).isEmpty());
        assertEquals(Arrays.asList("$"), walkPaths(tree, NodeWalker.WalkTarget.ANY, 1));
        assertEquals(Arrays.asList("$", "$.skip", "$.keep"),
                walkPaths(tree, NodeWalker.WalkTarget.ANY, 2));
        assertEquals(Arrays.asList("$", "$.skip", "$.skip[0]", "$.skip[1]", "$.keep", "$.keep.child"),
                walkPaths(tree, NodeWalker.WalkTarget.ANY, -1));

        List<String> visited = new ArrayList<>();
        NodeWalker.walk(tree, NodeWalker.WalkTarget.ANY, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (path, node) -> {
                    String name = path.rootedPathExpr();
                    visited.add(name);
                    return !name.equals("$.skip");
                });
        assertEquals(Arrays.asList("$", "$.skip", "$.keep", "$.keep.child"), visited);

        visited.clear();
        NodeWalker.walk(tree, NodeWalker.WalkTarget.ANY, NodeWalker.WalkOrder.BOTTOM_UP, -1,
                (path, node) -> {
                    visited.add(path.rootedPathExpr());
                    return true;
                });
        assertEquals(Arrays.asList("$.skip[0]", "$.skip[1]", "$.skip", "$.keep.child", "$.keep", "$"),
                visited);
    }

    @Test
    void setIterationMatchingAndWalkUseIterationIndexes() {
        Set<Object> set = new LinkedHashSet<>(Arrays.asList("first", 7, false));
        List<String> entries = new ArrayList<>();
        NodeWalker.forEachArray(set, (index, value) -> entries.add(index + ":" + value));
        assertEquals(Arrays.asList("0:first", "1:7", "2:false"), entries);
        assertFalse(NodeWalker.anyMatchInArray(set, (index, value) -> false));
        assertTrue(NodeWalker.anyMatchInArray(set, (index, value) -> index == 1 && value.equals(7)));
        assertFalse(NodeWalker.anyMatchInArray(set, (index, value) -> index == 3));
        assertEquals(Arrays.asList("$[0]", "$[1]", "$[2]"),
                walkPaths(set, NodeWalker.WalkTarget.VALUE, -1));
        assertEquals(Arrays.asList("$"), walkPaths(set, NodeWalker.WalkTarget.ARRAY, -1));

        NodeWalker.Access access = new NodeWalker.Access();
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray(set, 0, access));
        assertThrows(NodeException.class, () -> NodeWalker.accessForPutInArray(set, null, 0, access));
        NodeWalker.accessForPutInArray(set, null, null, access);
        assertTrue(access.puttable);
        assertNull(access.node);
    }

    @Test
    void objectAccessDistinguishesNullMissingAndPojoProperties() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("empty", null);
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForGetInObject(map, "empty", access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.accessForGetInObject(map, "missing", access);
        assertFalse(access.present);
        NodeWalker.accessForPutInObject(map, new TypeReference<Map<String, Integer>>() {}.getType(),
                "empty", access);
        assertTrue(access.puttable);
        assertEquals(Integer.class, access.type);

        JsonObject json = JsonObject.of("empty", null);
        NodeWalker.accessForGetInObject(json, "empty", access);
        assertTrue(access.present);
        NodeWalker.accessForGetInObject(json, "missing", access);
        assertFalse(access.present);
        NodeWalker.accessForPutInObject(json, null, "missing", access);
        assertTrue(access.puttable);
        assertEquals(Object.class, access.type);

        ReadWriteBean bean = new ReadWriteBean();
        bean.setWriteOnly("secret");
        NodeWalker.accessForGetInObject(bean, "readOnly", access);
        assertTrue(access.present);
        assertEquals("visible", access.node);
        NodeWalker.accessForPutInObject(bean, ReadWriteBean.class, "readOnly", access);
        assertFalse(access.puttable);
        assertEquals(String.class, access.type);
        NodeWalker.accessForGetInObject(bean, "writeOnly", access);
        assertFalse(access.present);
        NodeWalker.accessForPutInObject(bean, ReadWriteBean.class, "writeOnly", access);
        assertTrue(access.puttable);
        assertNull(access.node);
        assertEquals(String.class, access.type);
        NodeWalker.accessForPutInObject(bean, ReadWriteBean.class, "missing", access);
        assertFalse(access.puttable);
        assertNull(access.node);

        DynamicObject dynamic = new DynamicObject();
        dynamic.put("extra", null);
        NodeWalker.accessForGetInObject(dynamic, "extra", access);
        assertTrue(access.present);
        NodeWalker.accessForPutInObject(dynamic, DynamicObject.class, "extra", access);
        assertTrue(access.puttable);
        assertEquals(Object.class, access.type);
    }

    @Test
    void arrayAccessNormalizesIndexesAndDistinguishesAppendFromMissing() {
        NodeWalker.Access access = new NodeWalker.Access();
        List<String> list = new ArrayList<>(Arrays.asList("one", null));
        NodeWalker.accessForGetInArray(list, -1, access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.accessForGetInArray(list, -3, access);
        assertFalse(access.present);
        NodeWalker.accessForPutInArray(list, new TypeReference<List<String>>() {}.getType(), 2, access);
        assertTrue(access.puttable);
        assertEquals(String.class, access.type);
        assertNull(access.node);
        NodeWalker.accessForPutInArray(list, null, 3, access);
        assertFalse(access.puttable);
        NodeWalker.accessForPutInArray(list, null, -2, access);
        assertTrue(access.puttable);
        assertEquals("one", access.node);

        JsonArray json = JsonArray.of("one", null);
        NodeWalker.accessForGetInArray(json, -1, access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.accessForGetInArray(json, 2, access);
        assertFalse(access.present);
        NodeWalker.accessForPutInArray(json, null, 2, access);
        assertTrue(access.puttable);
        NodeWalker.accessForPutInArray(json, null, -3, access);
        assertFalse(access.puttable);

        int[] primitive = {4, 5};
        NodeWalker.accessForGetInArray(primitive, -1, access);
        assertTrue(access.present);
        assertEquals(5, access.node);
        NodeWalker.accessForPutInArray(primitive, int[].class, -1, access);
        assertEquals(int.class, access.type);
        assertEquals(5, access.node);
        assertTrue(access.puttable);
        NodeWalker.accessForPutInArray(primitive, int[].class, null, access);
        assertFalse(access.puttable);
        NodeWalker.accessForPutInArray(primitive, int[].class, 2, access);
        assertFalse(access.puttable);
    }

    @Test
    void metadataOnlyWriteAccessDoesNotReadChildren() {
        NodeWalker.Access access = new NodeWalker.Access();
        Map<String, String> map = new LinkedHashMap<String, String>() {
            @Override public String get(Object key) {
                throw new AssertionError("unexpected member read");
            }
        };
        map.put("value", "stored");
        access.node = "stale";
        NodeWalker.accessForPutInObject(map, new TypeReference<Map<String, String>>() {}.getType(),
                "value", access, false);
        assertTrue(access.puttable);
        assertEquals(String.class, access.type);
        assertNull(access.node);

        List<String> list = new ArrayList<String>() {
            @Override public String get(int index) {
                throw new AssertionError("unexpected element read");
            }
        };
        list.add("stored");
        Type type = new TypeReference<List<String>>() {}.getType();
        access.node = "stale";
        NodeWalker.accessForPutInArray(list, type, -1, access, false);
        assertTrue(access.puttable);
        assertEquals(String.class, access.type);
        assertNull(access.node);
        NodeWalker.accessForPutInArray(list, type, 1, access, false);
        assertTrue(access.puttable);
        NodeWalker.accessForPutInArray(list, type, 2, access, false);
        assertFalse(access.puttable);
    }

    @Test
    void structuralAccessRejectsWrongShapes() {
        NodeWalker.Access access = new NodeWalker.Access();
        assertThrows(NodeException.class, () -> NodeWalker.forEachObject(42, (key, value) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.anyMatchInObject(42, (key, value) -> true));
        assertThrows(NodeException.class, () -> NodeWalker.sizeInObject(42));
        assertThrows(NodeException.class, () -> NodeWalker.keySetInObject(42));
        assertThrows(NodeException.class, () -> NodeWalker.entrySetInObject(42));
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInObject(42, "key", access));
        assertThrows(NodeException.class, () -> NodeWalker.accessForPutInObject(42, null, "key", access));
        assertThrows(NodeException.class, () -> NodeWalker.forEachArray("scalar", (index, value) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.anyMatchInArray("scalar", (index, value) -> true));
        assertThrows(NodeException.class, () -> NodeWalker.sizeInArray("scalar"));
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray("scalar", 0, access));
        assertThrows(NodeException.class, () -> NodeWalker.accessForPutInArray("scalar", null, 0, access));
    }

    @Test
    void pojoAndContainerViewsExposeReadableMembersAndShortCircuit() {
        ReadWriteBean bean = new ReadWriteBean();
        bean.setWriteOnly("secret");
        List<String> keys = new ArrayList<>();
        NodeWalker.forEachObject(bean, (key, value) -> keys.add(key));
        assertEquals(Arrays.asList("readOnly"), keys);
        assertTrue(NodeWalker.anyMatchInObject(bean, (key, value) -> key.equals("readOnly")));
        assertFalse(NodeWalker.anyMatchInObject(bean, (key, value) -> key.equals("writeOnly")));
        assertEquals(1, NodeWalker.sizeInObject(bean));
        assertEquals("visible", NodeWalker.getInObject(bean, "readOnly"));
        assertNull(NodeWalker.getInObject(bean, "writeOnly"));
        assertTrue(NodeWalker.containsInObject(bean, "readOnly"));
        assertFalse(NodeWalker.containsInObject(bean, "writeOnly"));
        assertEquals(Arrays.asList("$.readOnly"), walkPaths(bean, NodeWalker.WalkTarget.VALUE, -1));

        List<Integer> numbers = Arrays.asList(1, 2, 3);
        AtomicInteger calls = new AtomicInteger();
        assertTrue(NodeWalker.anyMatchInArray(numbers, (index, value) -> {
            calls.incrementAndGet();
            return index == 1 && value.equals(2);
        }));
        assertEquals(2, calls.get());
        assertFalse(NodeWalker.anyMatchInArray(new int[]{1, 2}, (index, value) -> value.equals(3)));
        assertTrue(NodeWalker.anyMatchInArray(JsonArray.of(1, 2), (index, value) -> index == 1));
    }

    @Test
    void objectMutationRespectsMapJsonObjectAndPojoWriteRules() {
        Map<String, Object> map = new LinkedHashMap<>();
        assertNull(NodeWalker.putInObject(map, "key", 1));
        assertEquals(1, NodeWalker.putInObject(map, "key", 2));
        assertEquals(2, (int) NodeWalker.computeIfAbsentInObject(map, "key", key -> 3));
        assertEquals(2, NodeWalker.removeInObject(map, "key"));
        assertNull(NodeWalker.computeIfAbsentInObject(map, "missing", key -> null));
        assertFalse(map.containsKey("missing"));

        JsonObject json = JsonObject.of("key", 1);
        assertEquals(1, NodeWalker.putInObject(json, "key", 2));
        assertEquals(2, NodeWalker.removeInObject(json, "key"));
        assertEquals(3, (int) NodeWalker.computeIfAbsentInObject(json, "key", key -> 3));
        assertEquals(3, json.getNode("key"));

        ReadWriteBean bean = new ReadWriteBean();
        assertNull(NodeWalker.putInObject(bean, "writeOnly", "secret"));
        assertEquals("visible", NodeWalker.computeIfAbsentInObject(bean, "readOnly", key -> "new"));
        assertThrows(NodeException.class, () -> NodeWalker.putInObject(bean, "readOnly", "new"));
        assertThrows(NodeException.class, () -> NodeWalker.putInObject(bean, "missing", "new"));
        assertThrows(NodeException.class, () -> NodeWalker.removeInObject(bean, "readOnly"));
        assertThrows(NodeException.class, () -> NodeWalker.computeIfAbsentInObject(bean, "missing", key -> "new"));
    }

    @Test
    void arrayMutationRespectsAppendAndFixedSizeContainers() {
        List<Object> list = new ArrayList<>(Arrays.asList(1, 2));
        assertEquals(2, NodeWalker.setInArray(list, -1, 3));
        assertNull(NodeWalker.putInArray(list, 2, 4));
        NodeWalker.addInArray(list, 1, 5);
        assertEquals(Arrays.asList(1, 5, 3, 4), list);
        assertEquals(4, NodeWalker.removeInArray(list, -1));
        assertThrows(NodeException.class, () -> NodeWalker.setInArray(list, 3, 9));

        JsonArray json = JsonArray.of(1);
        assertNull(NodeWalker.putInArray(json, 1, 2));
        assertEquals(1, NodeWalker.setInArray(json, 0, 3));
        NodeWalker.addInArray(json, 4);
        assertEquals(2, NodeWalker.removeInArray(json, 1));
        assertEquals(Arrays.asList(3, 4), json.toList());

        int[] fixed = {1, 2};
        assertEquals(2, NodeWalker.putInArray(fixed, -1, 8));
        assertEquals(8, fixed[1]);
        assertThrows(NodeException.class, () -> NodeWalker.putInArray(fixed, 2, 9));
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(fixed, 9));
        assertThrows(NodeException.class, () -> NodeWalker.removeInArray(fixed, 0));

        Set<Object> set = new LinkedHashSet<>();
        NodeWalker.addInArray(set, "item");
        assertTrue(set.contains("item"));
        assertEquals(1, NodeWalker.sizeInArray(set));
        assertThrows(NodeException.class, () -> NodeWalker.containsInArray(set, 0));
        assertThrows(NodeException.class, () -> Nodes.containsInArray(Optional.of(Optional.of(set)), -1));
        assertThrows(NodeException.class, () -> NodeWalker.setInArray(set, 0, "new"));
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(set, 0, "new"));
        assertThrows(NodeException.class, () -> NodeWalker.removeInArray(set, 0));
    }

    @Test
    void createMissingNodesUsesRequestedContainerShape() {
        assertTrue(NodeWalker.createObjectNode(null) instanceof Map);
        assertTrue(NodeWalker.createObjectNode(JsonObject.class) instanceof JsonObject);
        assertTrue(NodeWalker.createArrayNode(null) instanceof List);
        assertTrue(NodeWalker.createArrayNode(JsonArray.class) instanceof JsonArray);
        assertTrue(NodeWalker.createArrayNode(LinkedHashSet.class) instanceof LinkedHashSet);
        assertThrows(NodeException.class, () -> NodeWalker.createObjectNode(String.class));
        assertThrows(NodeException.class, () -> NodeWalker.createArrayNode(String.class));
    }

    @Test
    void optionalObjectReadsKeepStoredValuesAndLiveViews() {
        Map<String, Object> map = new LinkedHashMap<>();
        Optional<String> empty = Optional.empty();
        Optional<OptionalInt> value = Optional.of(OptionalInt.of(7));
        map.put("empty", empty);
        map.put("value", value);
        Object wrapped = Optional.of(Optional.of(map));

        assertEquals(2, NodeWalker.sizeInObject(wrapped));
        assertSame(empty, NodeWalker.getInObject(wrapped, "empty"));
        assertSame(value, NodeWalker.getInObject(wrapped, "value"));
        assertEquals(7, NodeWalker.getInObject(wrapped, "value", Integer.class));
        assertNull(NodeWalker.getInObject(wrapped, "missing"));
        assertTrue(NodeWalker.containsInObject(wrapped, "empty"));
        assertFalse(NodeWalker.containsInObject(wrapped, "missing"));
        assertEquals(map.keySet(), NodeWalker.keySetInObject(wrapped));
        assertEquals(map.entrySet(), NodeWalker.entrySetInObject(wrapped));
        Map<String, Object> visited = new LinkedHashMap<>();
        NodeWalker.forEachObject(wrapped, visited::put);
        assertEquals(map, visited);
        assertTrue(NodeWalker.anyMatchInObject(wrapped, (key, child) -> child == value));

        NodeWalker.Access access = new NodeWalker.Access();
        access.type = String.class;
        access.puttable = true;
        NodeWalker.accessForGetInObject(wrapped, "empty", access);
        assertTrue(access.present);
        assertSame(empty, access.node);
        NodeWalker.accessForGetInObject(wrapped, "missing", access);
        assertFalse(access.present);
        assertNull(access.node);
        assertSame(String.class, access.type);
        assertTrue(access.puttable);

        Set<String> keys = NodeWalker.keySetInObject(wrapped);
        Set<Map.Entry<String, Object>> entries = NodeWalker.entrySetInObject(wrapped);
        map.put("later", 3);
        assertTrue(keys.contains("later"));
        assertEquals(3, entries.size());

        assertEquals("visible", NodeWalker.getInObject(Optional.of(new ReadWriteBean()), "readOnly"));
        assertEquals(1, NodeWalker.sizeInObject(Optional.of(new ReadWriteBean())));
        assertEquals(1, NodeWalker.getInObject(Optional.of(JsonObject.of("x", 1)), "x"));
        DynamicObject dynamic = new DynamicObject();
        dynamic.put("extra", 2);
        NodeWalker.accessForGetInObject(Optional.of(dynamic), "extra", access);
        assertTrue(access.present);
        assertEquals(2, access.node);
    }

    @Test
    void optionalArrayReadsKeepStoredValuesAndIndexRules() {
        OptionalLong empty = OptionalLong.empty();
        OptionalDouble value = OptionalDouble.of(3.5);
        List<Object> list = new LinkedList<>(Arrays.asList(value, empty));
        Object wrapped = Optional.of(Optional.of(list));
        assertEquals(2, NodeWalker.sizeInArray(wrapped));
        assertTrue(NodeWalker.containsInArray(wrapped, -1));
        assertFalse(NodeWalker.containsInArray(wrapped, -3));
        assertSame(empty, NodeWalker.getInArray(wrapped, -1));
        assertEquals(3.5, NodeWalker.getInArray(wrapped, 0, Double.class));
        assertNull(NodeWalker.getInArray(wrapped, 2));
        assertSame(value, NodeWalker.iteratorInArray(wrapped).next());
        List<Object> visited = new ArrayList<>();
        NodeWalker.forEachArray(wrapped, (i, child) -> visited.add(child));
        assertEquals(list, visited);
        AtomicInteger calls = new AtomicInteger();
        assertTrue(NodeWalker.anyMatchInArray(wrapped, (i, child) -> {
            calls.incrementAndGet();
            return child == value;
        }));
        assertEquals(1, calls.get());

        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForGetInArray(wrapped, -1, access);
        assertTrue(access.present);
        assertSame(empty, access.node);
        NodeWalker.accessForGetInArray(wrapped, 2, access);
        assertFalse(access.present);
        assertNull(access.node);

        assertEquals(2, NodeWalker.getInArray(Optional.of(new int[]{1, 2}), -1));
        assertEquals(2, NodeWalker.getInArray(Optional.of(JsonArray.of(1, 2)), -1));
        Object set = Optional.of(new LinkedHashSet<>(Arrays.asList(1, 2)));
        assertEquals(2, NodeWalker.sizeInArray(set));
        assertTrue(NodeWalker.anyMatchInArray(set, (i, child) -> i == 1 && child.equals(2)));
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(set, 0));
        assertThrows(NodeException.class, () -> NodeWalker.accessForGetInArray(set, 0, access));
    }

    @Test
    void optionalWalkVisitsStoredValuesWithoutExtraDepth() {
        Map<String, Object> map = new LinkedHashMap<>();
        List<Object> array = Arrays.asList(OptionalInt.of(1), OptionalLong.of(2), OptionalDouble.of(3.5),
                Optional.of(Optional.empty()), OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty());
        map.put("array", Optional.of(Optional.of(array)));
        map.put("text", Optional.of("s"));
        map.put("boolean", Optional.of(true));
        map.put("unknown", Optional.of(new Object()));
        Object root = Optional.of(Optional.of(map));
        Map<String, Object> visited = new LinkedHashMap<>();
        NodeWalker.walk(root, (path, value) -> {
            visited.put(path.rootedPathExpr(), value);
            return true;
        });
        assertSame(root, visited.get("$"));
        assertSame(map.get("array"), visited.get("$.array"));
        assertEquals(array, Arrays.asList(visited.get("$.array[0]"), visited.get("$.array[1]"),
                visited.get("$.array[2]"), visited.get("$.array[3]"), visited.get("$.array[4]"),
                visited.get("$.array[5]"), visited.get("$.array[6]")));
        assertEquals(Optional.of("s"), visited.get("$.text"));
        assertEquals(Optional.of(true), visited.get("$.boolean"));
        assertSame(map.get("unknown"), visited.get("$.unknown"));
        assertEquals(12, visited.size());
        assertEquals(Arrays.asList("$.array[3]", "$.array[4]", "$.array[5]", "$.array[6]"),
                walkPaths(root, NodeWalker.WalkTarget.NULL, -1));
        assertEquals(Arrays.asList("$.array[0]", "$.array[1]", "$.array[2]"),
                walkPaths(root, NodeWalker.WalkTarget.NUMBER, -1));
        List<Object> numbers = new ArrayList<>();
        NodeWalker.walk(root, NodeWalker.WalkTarget.NUMBER, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (path, value) -> {
                    numbers.add(value);
                    return true;
                });
        assertEquals(array.subList(0, 3), numbers);
        List<Object> nulls = new ArrayList<>();
        NodeWalker.walk(root, NodeWalker.WalkTarget.NULL, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (path, value) -> {
                    nulls.add(value);
                    return true;
                });
        assertEquals(array.subList(3, 7), nulls);
        assertEquals(Arrays.asList("$", "$.array", "$.text", "$.boolean", "$.unknown"),
                walkPaths(root, NodeWalker.WalkTarget.ANY, 2));
        assertEquals(Arrays.asList("$.unknown"), walkPaths(root, NodeWalker.WalkTarget.UNKNOWN, -1));
        assertEquals(Arrays.asList("$"), walkPaths(OptionalInt.empty(), NodeWalker.WalkTarget.NULL, 1));

        List<String> paths = new ArrayList<>();
        NodeWalker.walk(root, NodeWalker.WalkTarget.CONTAINER, NodeWalker.WalkOrder.BOTTOM_UP, -1,
                (path, value) -> {
                    paths.add(path.rootedPathExpr());
                    return true;
                });
        assertEquals(Arrays.asList("$.array", "$"), paths);
        paths.clear();
        NodeWalker.walk(root, NodeWalker.WalkTarget.ANY, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (path, value) -> {
                    paths.add(path.rootedPathExpr());
                    return !path.rootedPathExpr().equals("$.array");
                });
        assertEquals(Arrays.asList("$", "$.array", "$.text", "$.boolean", "$.unknown"), paths);
        paths.clear();
        NodeWalker.walk(root, NodeWalker.WalkTarget.ANY, NodeWalker.WalkOrder.TOP_DOWN, -1,
                (path, value) -> {
                    paths.add(path.rootedPathExpr());
                    return !path.rootedPathExpr().equals("$");
                });
        assertEquals(Arrays.asList("$"), paths);
    }

    @Test
    void optionalContainerReadsFollowExistingNullAndWrongShapeRules() {
        Object empty = Optional.of(Optional.empty());
        NodeWalker.forEachObject(empty, (key, child) -> {
            throw new AssertionError("empty Optional has no members");
        });
        assertThrows(NullPointerException.class, () -> NodeWalker.sizeInObject(empty));
        assertThrows(NullPointerException.class, () -> NodeWalker.sizeInArray(empty));
        assertThrows(NullPointerException.class, () -> NodeWalker.forEachArray(empty, (i, child) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.getInObject(OptionalInt.of(1), "x"));
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(Optional.of("s"), 0));
        assertThrows(NodeException.class, () -> NodeWalker.sizeInObject(Optional.of(Arrays.asList(1))));
        assertThrows(NodeException.class, () -> NodeWalker.sizeInArray(Optional.of(JsonObject.of("x", 1))));
    }

    @Test
    void optionalObjectMutationsPreserveOwnerAndPhysicalChildren() {
        Map<String, Object> map = new LinkedHashMap<>();
        Optional<?> empty = Optional.empty();
        map.put("empty", empty);
        Object wrapped = Optional.of(Optional.of(map));
        assertNull(NodeWalker.putInObject(wrapped, "x", OptionalInt.of(1)));
        assertEquals(OptionalInt.of(1), NodeWalker.putInObject(wrapped, "x", OptionalLong.of(2)));
        assertSame(empty, NodeWalker.computeIfAbsentInObject(wrapped, "empty", key -> {
            throw new AssertionError("physically present value");
        }));
        assertEquals(3, (int) NodeWalker.computeIfAbsentInObject(wrapped, "new", key -> 3));
        assertTrue(NodeWalker.replaceAllInObject(wrapped, (key, child) ->
                key.equals("x") ? OptionalDouble.of(4) : child));
        assertFalse(NodeWalker.replaceAllInObject(wrapped, (key, child) -> child));
        assertTrue(NodeWalker.removeIfInObject(wrapped, (key, child) -> child == empty));
        assertEquals(OptionalDouble.of(4), NodeWalker.removeInObject(wrapped, "x"));
        assertEquals(1, map.size());

        JsonObject json = JsonObject.of("x", 1);
        assertEquals(1, NodeWalker.putInObject(Optional.of(json), "x", 2));
        assertEquals(2, json.getNode("x"));

        OptionalBean bean = new OptionalBean();
        Object owner = Optional.of(bean);
        OptionalInt replacement = OptionalInt.of(8);
        assertNull(NodeWalker.putInObject(owner, "number", replacement));
        assertSame(replacement, bean.number);
        assertTrue(NodeWalker.replaceAllInObject(owner, (key, child) ->
                key.equals("number") ? OptionalInt.empty() : child));
        assertFalse(bean.number.isPresent());
        assertEquals(OptionalInt.empty(), NodeWalker.removeInObject(owner, "number"));
        assertNull(bean.number);
        NodeWalker.putInObject(owner, "number", replacement);
        assertTrue(NodeWalker.removeIfInObject(owner, (key, child) -> true));
        assertNull(bean.number);
        assertFalse(NodeWalker.removeIfInObject(owner, (key, child) -> true));
    }

    @Test
    void optionalArrayMutationsPreserveExistingContainerRules() {
        List<Object> list = new ArrayList<>(Arrays.asList(1, OptionalInt.of(2)));
        Object wrapped = Optional.of(Optional.of(list));
        assertEquals(OptionalInt.of(2), NodeWalker.setInArray(wrapped, -1, 3));
        assertNull(NodeWalker.putInArray(wrapped, 2, 4));
        NodeWalker.addInArray(wrapped, 1, 5);
        NodeWalker.addInArray(wrapped, OptionalLong.of(6));
        assertEquals(OptionalLong.of(6), NodeWalker.removeInArray(wrapped, -1));
        assertEquals(Arrays.asList(1, 5, 3, 4), list);

        JsonArray json = JsonArray.of(1);
        NodeWalker.addInArray(Optional.of(json), 2);
        assertEquals(2, json.getNode(1));

        int[] fixed = {1, 2};
        Object fixedOwner = Optional.of(fixed);
        assertEquals(2, NodeWalker.setInArray(fixedOwner, -1, 9));
        assertEquals(9, fixed[1]);
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(fixedOwner, 3));
        assertThrows(NodeException.class, () -> NodeWalker.removeInArray(fixedOwner, 0));

        Set<Object> set = new LinkedHashSet<>();
        Object setOwner = Optional.of(set);
        NodeWalker.addInArray(setOwner, 7);
        assertTrue(set.contains(7));
        assertThrows(NodeException.class, () -> NodeWalker.setInArray(setOwner, 0, 8));
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(setOwner, 0, 8));
        assertThrows(NodeException.class, () -> NodeWalker.removeInArray(setOwner, 0));
    }

    @Test
    void optionalPutAccessRetainsDeclaredContentTypes() {
        NodeWalker.Access access = new NodeWalker.Access();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("child", Optional.empty());
        Object wrapped = Optional.of(Optional.of(map));
        Type mapType = new TypeReference<Optional<Optional<Map<String, Optional<ReadWriteBean>>>>>() {}.getType();
        Type childType = new TypeReference<Optional<ReadWriteBean>>() {}.getType();
        NodeWalker.accessForPutInObject(wrapped, mapType, "child", access);
        assertTrue(access.puttable);
        assertSame(map.get("child"), access.node);
        assertEquals(childType, access.type);
        Object created = NodeWalker.createObjectNode(access.type);
        assertTrue(((Optional<?>) created).get() instanceof ReadWriteBean);
        NodeWalker.putInObject(wrapped, "child", created);
        assertSame(created, map.get("child"));

        GenericOptionalBean<ReadWriteBean> bean = new GenericOptionalBean<>();
        Type beanType = new TypeReference<Optional<GenericOptionalBean<ReadWriteBean>>>() {}.getType();
        NodeWalker.accessForPutInObject(Optional.of(bean), beanType, "child", access);
        assertTrue(access.puttable);
        assertEquals(childType, access.type);

        List<Object> list = new ArrayList<>();
        Type listType = new TypeReference<Optional<List<Optional<ReadWriteBean>>>>() {}.getType();
        NodeWalker.accessForPutInArray(Optional.of(list), listType, null, access);
        assertTrue(access.puttable);
        assertNull(access.node);
        assertEquals(childType, access.type);
        NodeWalker.addInArray(Optional.of(list), NodeWalker.createObjectNode(access.type));
        assertTrue(((Optional<?>) list.get(0)).get() instanceof ReadWriteBean);

        Type setType = new TypeReference<Optional<Set<Optional<ReadWriteBean>>>>() {}.getType();
        NodeWalker.accessForPutInArray(Optional.of(new LinkedHashSet<>()), setType, null, access);
        assertTrue(access.puttable);
        assertEquals(childType, access.type);

        Optional<?>[] array = {Optional.empty()};
        Type arrayType = new TypeReference<Optional<Optional<ReadWriteBean>[]>>() {}.getType();
        NodeWalker.accessForPutInArray(Optional.of(array), arrayType, 0, access);
        assertTrue(access.puttable);
        assertEquals(childType, access.type);
        NodeWalker.setInArray(Optional.of(array), 0, NodeWalker.createObjectNode(access.type));
        assertTrue(array[0].get() instanceof ReadWriteBean);
        NodeWalker.accessForPutInArray(Optional.of(array), arrayType, 1, access);
        assertFalse(access.puttable);

        NodeWalker.accessForPutInObject(Optional.of(map), Object.class, "child", access);
        assertTrue(access.puttable);
        assertSame(created, access.node);
        assertEquals(Object.class, Types.rawClazz(access.type));
    }

    @Test
    void optionalCreationPreservesDeclaredWrapperLayers() {
        Type nested = new TypeReference<Optional<Optional<Map<String, Integer>>>>() {}.getType();
        Optional<?> object = (Optional<?>) Nodes.createObjectNode(nested);
        assertTrue(((Optional<?>) object.get()).get() instanceof Map);
        assertTrue(((Map<?, ?>) ((Optional<?>) object.get()).get()).isEmpty());

        Type listType = new TypeReference<Optional<List<Integer>>>() {}.getType();
        Optional<?> array = (Optional<?>) Nodes.createArrayNode(listType);
        assertTrue(array.get() instanceof List);
        assertTrue(((List<?>) array.get()).isEmpty());

        Optional<?> raw = (Optional<?>) NodeWalker.createObjectNode(Optional.class);
        assertTrue(raw.get() instanceof Map);
        assertThrows(NodeException.class, () -> NodeWalker.createObjectNode(OptionalInt.class));
        assertThrows(NodeException.class, () -> NodeWalker.createArrayNode(OptionalLong.class));
        assertThrows(NodeException.class, () -> NodeWalker.createObjectNode(OptionalDouble.class));
        assertThrows(NodeException.class, () -> NodeWalker.createArrayNode(
                new TypeReference<Optional<String>>() {}.getType()));
        assertThrows(NodeException.class, () -> NodeWalker.createObjectNode(listType));
    }

    @Test
    void rawOwnerPutAccessPreservesDeclaredUpperBounds() {
        BoundedBean<JsonObject> bean = new BoundedBean<>();
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForPutInObject(bean, BoundedBean.class, "child", access);
        assertEquals(JsonObject.class, Types.rawClazz(access.type));

        JsonPath.parse("$.child.name").ensurePut(bean, "test");
        assertEquals("test", bean.child.getNode("name"));

        NodeWalker.accessForPutInObject(Optional.of(bean), Optional.class, "optionalChild", access);
        assertEquals(Optional.class, Types.rawClazz(access.type));
        assertEquals(JsonObject.class,
                Types.rawClazz(Types.resolveTypeArgument(access.type, Optional.class, 0)));
        Object created = NodeWalker.createObjectNode(access.type);
        NodeWalker.putInObject(bean, "optionalChild", created);
        assertTrue(bean.optionalChild.get() instanceof JsonObject);

        JsonPath.parse("$.optionalChild.name").ensurePut(bean, "optional");
        assertEquals("optional", bean.optionalChild.get().getNode("name"));
    }

    @Test
    void optionalEmptyOwnersCannotBeMutatedInPlace() {
        Object empty = Optional.of(Optional.empty());
        NodeWalker.Access access = new NodeWalker.Access();
        assertThrows(NullPointerException.class, () -> NodeWalker.putInObject(empty, "x", 1));
        assertThrows(NullPointerException.class, () -> NodeWalker.addInArray(empty, 1));
        assertThrows(NullPointerException.class, () -> NodeWalker.accessForPutInObject(empty, Optional.class, "x", access));
        assertThrows(NullPointerException.class, () -> NodeWalker.accessForPutInArray(empty, Optional.class, 0, access));
        assertThrows(NodeException.class, () -> NodeWalker.putInObject(OptionalInt.of(1), "x", 2));
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(OptionalDouble.of(1), 2));
    }

    static class OptionalBean {
        public OptionalInt number = OptionalInt.empty();
    }

    static class BoundedBean<T extends JsonObject> {
        public T child;
        public Optional<T> optionalChild = Optional.empty();
    }

    static class GenericOptionalBean<T> {
        public Optional<T> child = Optional.empty();
    }

    private static List<String> walkPaths(Object root, NodeWalker.WalkTarget target, int depth) {
        List<String> paths = new ArrayList<>();
        NodeWalker.walk(root, target, NodeWalker.WalkOrder.TOP_DOWN, depth, (path, node) -> {
            paths.add(path.rootedPathExpr());
            return true;
        });
        return paths;
    }

    @NodeValue
    static class BoundValue {
        final String raw;

        BoundValue(String raw) {
            this.raw = raw;
        }

        @ValueToRaw
        String toRaw() {
            return raw;
        }

        @RawToValue
        static BoundValue fromRaw(String raw) {
            return new BoundValue(raw);
        }
    }

    static class ReadWriteBean {
        private final String readOnly = "visible";
        private String writeOnly;

        public String getReadOnly() {
            return readOnly;
        }

        public void setWriteOnly(String writeOnly) {
            this.writeOnly = writeOnly;
        }
    }

    static class WriteOnlyJojo extends JsonObject {
        private String writeOnly;

        WriteOnlyJojo(Map<String, Object> members) {
            super(members);
        }

        public void setWriteOnly(String writeOnly) {
            this.writeOnly = writeOnly;
        }
    }

    static class DynamicObject extends JsonObject {}

}
