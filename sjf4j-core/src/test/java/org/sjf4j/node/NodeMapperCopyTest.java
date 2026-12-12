package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.TypeReference;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapperFixtures.Box;
import org.sjf4j.node.NodeMapperFixtures.GenericUser;
import org.sjf4j.node.NodeMapperFixtures.Profile;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.sjf4j.node.NodeMapperFixtures.profile;

@SuppressWarnings("unchecked")
class NodeMapperCopyTest {
    @Test
    void copyRecreatesNestedMutableNodesWhileConvertPreservesIdentity() {
        Profile source = profile();

        assertSame(source, NodeMapper.convert(source, Profile.class, false, NodeConfig.DEFAULT));

        Profile copied = (Profile) NodeMapper.convert(source, source.getClass(), true, NodeConfig.DEFAULT);

        assertNotSame(source, copied);
        assertNotSame(source.aliases, copied.aliases);
        assertNotSame(source.scores, copied.scores);
        assertNotSame(source.ranks, copied.ranks);
        assertNotSame(source.details, copied.details);

        copied.aliases.add("new");
        copied.details.getJsonObject("address").put("city", "Rome");
        copied.ranks[0] = 99;
        assertEquals(Arrays.asList("Ada", "A"), source.aliases);
        assertEquals("Oslo", source.details.getJsonObject("address").getString("city"));
        assertArrayEquals(new int[]{3, 5}, source.ranks);
    }

    @Test
    void convertDeepCopyControlsNestedContainerIdentity() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", "value");
        JsonObject nested = JsonObject.of("value", 1);
        map.put("nested", nested);
        JsonObject shallowObject = (JsonObject) NodeMapper.convert(map, JsonObject.class, false, NodeConfig.DEFAULT);
        JsonObject deepObject = (JsonObject) NodeMapper.convert(map, JsonObject.class, true, NodeConfig.DEFAULT);
        map.put("later", 2);

        assertFalse(shallowObject.containsKey("later"));
        assertFalse(deepObject.containsKey("later"));
        assertSame(nested, shallowObject.getJsonObject("nested"));
        assertNotSame(nested, deepObject.getJsonObject("nested"));

        List<Object> list = new ArrayList<>();
        list.add(1);
        JsonArray shallowArray = (JsonArray) NodeMapper.convert(list, JsonArray.class, false, NodeConfig.DEFAULT);
        JsonArray deepArray = (JsonArray) NodeMapper.convert(list, JsonArray.class, true, NodeConfig.DEFAULT);
        list.add(2);

        assertEquals(1, shallowArray.size());
        assertEquals(1, deepArray.size());
    }

    @Test
    void deepCopiesGenericPojoMembersFromParameterizedSource() {
        LinkedHashMap<String, Object> meta = new LinkedHashMap<>();
        meta.put("active", true);
        LinkedHashMap<String, Object> rawUser = new LinkedHashMap<>();
        rawUser.put("name", "A");
        rawUser.put("meta", meta);
        Box<Map<String, Object>> source = new Box<>();
        source.value = rawUser;

        Box<GenericUser> bound = (Box<GenericUser>) NodeMapper.convert(
                source, new TypeReference<Box<GenericUser>>() {}.getType(), true, NodeConfig.DEFAULT);

        assertNotSame(source, bound);
        assertInstanceOf(GenericUser.class, bound.value);
        assertEquals("A", bound.value.name);
        assertInstanceOf(Map.class, bound.value.meta);
        assertNotSame(meta, bound.value.meta);
    }

    @Test
    void typedContainerDeepCopyDoesNotAliasPojoMembers() {
        LinkedHashMap<String, Object> meta = new LinkedHashMap<>();
        meta.put("active", true);
        LinkedHashMap<String, Object> rawUser = new LinkedHashMap<>();
        rawUser.put("name", "A");
        rawUser.put("meta", meta);
        List<Map<String, Object>> source = new ArrayList<>();
        source.add(rawUser);

        List<GenericUser> deepCopied = (List<GenericUser>) NodeMapper.convert(
                source, new TypeReference<List<GenericUser>>() {}.getType(), true, NodeConfig.DEFAULT);

        assertNotSame(source, deepCopied);
        assertNotSame(meta, deepCopied.get(0).meta);
    }

    @Test
    void parameterizedContainersTraverseEvenForCompatibleShallowSources() {
        JsonObject nested = JsonObject.of("n", 1);
        List<Map<String, Object>> source = new ArrayList<>();
        source.add(new LinkedHashMap<>(Map.of("child", nested)));
        Type type = new TypeReference<List<Map<String, Object>>>() {}.getType();

        List<Map<String, Object>> shallow = (List<Map<String, Object>>) NodeMapper.convert(
                source, type, false, NodeConfig.DEFAULT);
        List<Map<String, Object>> deep = (List<Map<String, Object>>) NodeMapper.convert(
                source, type, true, NodeConfig.DEFAULT);

        assertNotSame(source, shallow);
        assertNotSame(source.get(0), shallow.get(0));
        assertSame(nested, shallow.get(0).get("child"));
        assertNotSame(nested, deep.get(0).get("child"));
        ((JsonObject) deep.get(0).get("child")).put("n", 2);
        assertEquals(1, nested.getInt("n"));
        assertSame(source, NodeMapper.convert(source, List.class, false, NodeConfig.DEFAULT));
    }

    @Test
    void deepCopyOfObjectAndGenericPojoPreservesRuntimeStructure() {
        Box<List<JsonObject>> source = new Box<>();
        source.value = new ArrayList<>(List.of(JsonObject.of("id", 1)));
        Type type = new TypeReference<Box<List<JsonObject>>>() {}.getType();

        Box<List<JsonObject>> shallow = (Box<List<JsonObject>>) NodeMapper.convert(
                source, type, false, NodeConfig.DEFAULT);
        Box<List<JsonObject>> deep = (Box<List<JsonObject>>) NodeMapper.convert(
                source, type, true, NodeConfig.DEFAULT);
        Object untyped = NodeMapper.convert(source, Object.class, true, NodeConfig.DEFAULT);

        assertNotSame(source, shallow);
        assertNotSame(source.value, shallow.value);
        assertSame(source.value.get(0), shallow.value.get(0));
        assertNotSame(source.value.get(0), deep.value.get(0));
        assertInstanceOf(Box.class, untyped);
        assertInstanceOf(List.class, ((Box<?>) untyped).value);
        assertNotSame(source.value.get(0), ((List<?>) ((Box<?>) untyped).value).get(0));
    }

    @Test
    void sequentialListDeepCopyAndRawConversionKeepOrderAndPaths() {
        JsonObject nested = JsonObject.of("value", 1);
        LinkedList<Object> source = new LinkedList<>();
        source.add(nested);
        source.add('A');

        List<Object> copied = (List<Object>) NodeMapper.convert(source, Object.class, true, NodeConfig.DEFAULT);
        assertNotSame(source, copied);
        assertNotSame(nested, copied.get(0));
        assertEquals('A', copied.get(1));

        List<Object> raw = (List<Object>) NodeMapper.convertToRaw(source, NodeConfig.DEFAULT);
        assertEquals(Arrays.asList(Map.of("value", 1), "A"), raw);
        assertNotSame(nested, raw.get(0));

        source.add(new Object());
        BindingException error = assertThrows(BindingException.class,
                () -> NodeMapper.convertToRaw(source, NodeConfig.DEFAULT));
        assertTrue(error.getMessage().contains("$[2]"));
    }

    @Test
    void primitiveArraysRetainValuesAndAreDetached() {
        Object[] sources = {
                new boolean[]{true, false},
                new byte[]{Byte.MIN_VALUE, Byte.MAX_VALUE},
                new char[]{'A', (char) 0, Character.MAX_VALUE},
                new short[]{Short.MIN_VALUE, Short.MAX_VALUE},
                new int[]{Integer.MIN_VALUE, Integer.MAX_VALUE},
                new long[]{Long.MIN_VALUE, Long.MAX_VALUE},
                new float[]{-0.0f, Float.NaN, Float.POSITIVE_INFINITY},
                new double[]{-0.0d, Double.NaN, Double.NEGATIVE_INFINITY},
                new int[0]
        };
        for (Object source : sources) {
            Object copied = NodeMapper.convert(source, source.getClass(), true, NodeConfig.DEFAULT);
            assertNotSame(source, copied);
            assertEquals(source.getClass(), copied.getClass());
            assertTrue(Arrays.deepEquals(new Object[]{source}, new Object[]{copied}));
            assertSame(source, NodeMapper.convert(source, source.getClass(), false, NodeConfig.DEFAULT));
        }
    }

    @Test
    void primitiveArraysRemainDetachedInsideNestedArraysAndContainers() {
        int[][] source = {{1, 2}, null, {3}};
        int[][] copied = (int[][]) NodeMapper.convert(source, int[][].class, true, NodeConfig.DEFAULT);
        assertNotSame(source, copied);
        assertNotSame(source[0], copied[0]);
        assertTrue(Arrays.deepEquals(source, copied));
        copied[0][0] = 9;
        assertEquals(1, source[0][0]);

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("items", source);
        Map<?, ?> mapCopy = (Map<?, ?>) NodeMapper.convert(map, Object.class, true, NodeConfig.DEFAULT);
        int[][] nested = (int[][]) mapCopy.get("items");
        assertNotSame(source, nested);
        assertNotSame(source[2], nested[2]);
        nested[2][0] = 8;
        assertEquals(3, source[2][0]);
    }

    @Test
    void deepConvertBetweenDifferentArrayTypesStillConvertsElements() {
        int[] source = {1, -2, 3};
        long[] converted = (long[]) NodeMapper.convert(source, long[].class, true, NodeConfig.DEFAULT);
        assertArrayEquals(new long[]{1, -2, 3}, converted);
        assertArrayEquals(new int[]{1, -2, 3}, source);
    }

}
