package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class OptionalRuntimeContractTest {

    @Test
    void directContainerAccessAgreesWithPathWithoutLosingStoredValues() {
        Optional<OptionalInt> empty = Optional.of(OptionalInt.empty());
        Optional<String> present = Optional.of("x");
        JsonObject object = JsonObject.of("empty", empty, "present", present);
        assertTrue(object.containsKey("empty"));
        assertFalse(object.hasNonNull("empty"));
        assertFalse(object.hasNonNullByPath("$.empty"));
        assertSame(empty, object.getNode("empty"));
        assertEquals("fallback", object.getNode("empty", "fallback"));
        assertSame(present, object.getNode("present", "fallback"));
        assertTrue(object.hasNonNull("present"));

        JsonArray array = JsonArray.of(empty, present);
        assertTrue(array.containsIndex(0));
        assertFalse(array.hasNonNull(0));
        assertSame(empty, array.getNode(0));
        assertEquals("fallback", array.getNode(0, "fallback"));
        assertSame(present, array.getNode(-1, "fallback"));
        array.addNonNull(OptionalLong.empty());
        array.addAll(Optional.empty());
        assertEquals(2, array.size());
        array.addAll(Optional.of(Collections.singletonList(present)));
        assertSame(present, array.getNode(2));
    }

    @Test
    void pruneDescendsThroughWrappersWithoutRemovingArrayPositions() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("empty", OptionalInt.empty());
        map.put("present", Optional.of("x"));
        JsonObject nested = JsonObject.of("empty", Optional.empty(), "map", Optional.of(map));
        JsonArray array = JsonArray.of(Optional.empty(), Optional.of(nested));
        JsonObject root = JsonObject.of("array", Optional.of(array), "empty", Optional.of(Optional.empty()));

        root.deepPruneNulls();

        assertFalse(root.containsKey("empty"));
        assertFalse(nested.containsKey("empty"));
        assertFalse(map.containsKey("empty"));
        assertEquals(Optional.of("x"), map.get("present"));
        assertEquals(2, array.size());
        assertEquals(Optional.empty(), array.getNode(0));
        assertSame(nested, ((Optional<?>) array.getNode(1)).get());
    }

    @Test
    void inspectionShowsWrapperAndRecursivelyHidesValueInShape() {
        Object value = Optional.of(JsonObject.of("secret", "hidden"));
        assertEquals("@Optional(J{secret=hidden})", Nodes.inspect(value));
        assertEquals("@Optional(J{secret=String})", Nodes.shape(value));
        assertEquals("@OptionalInt(null)", Nodes.inspect(OptionalInt.empty()));
    }

    @Test
    void mappingRetainsGenericArrayComponentTypes() {
        TypeReference<Optional<Long>[]> type = new TypeReference<Optional<Long>[]>() {};
        Optional<Long>[] array = Sjf4j.global().convert(Arrays.asList(1, null), type);
        assertEquals(Optional.of(1L), array[0]);
        assertEquals(Optional.empty(), array[1]);
        Optional<Long>[] fromSet = Sjf4j.global().convert(new LinkedHashSet<>(Arrays.asList(2, null)), type);
        assertEquals(Optional.of(2L), fromSet[0]);
        assertEquals(Optional.empty(), fromSet[1]);
    }

    @Test
    void streamEvaluationFlattensWrappedListsAndSkipsEmptyResults() {
        JsonObject root = JsonObject.of("values", Optional.of(Arrays.asList(1, 2)),
                "empty", Optional.of(Optional.empty()), "scalar", Optional.of("x"),
                "strings", Optional.of(Arrays.asList("1", "2")));
        assertEquals(Arrays.asList(1, 2), NodeStream.of(root).evalByPath("$.values", Integer.class).toList());
        assertEquals(Arrays.asList(1, 2), NodeStream.of(root).evalAsByPath("$.strings", Integer.class).toList());
        assertTrue(NodeStream.of(root).evalByPath("$.empty", Object.class).toList().isEmpty());
        assertSame(root.getNode("scalar"), NodeStream.of(root).evalByPath("$.scalar", Object.class).toList().get(0));
    }
}
