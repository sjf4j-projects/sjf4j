package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.annotation.node.NodeProperty;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.sjf4j.patch.Patches.ArrayDiff.INDEXED;
import static org.sjf4j.patch.Patches.ArrayDiff.MYERS;

class PatchDiffTest {

    private static List<Object> list(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    private static PatchOperation op(JsonPatch patch, int index) {
        return (PatchOperation) patch.getNode(index);
    }

    private static void assertRoundTrip(Object source, Object target, Patches.ArrayDiff algorithm) {
        JsonPatch patch = JsonPatch.diff(source, target, algorithm);
        assertTrue(Nodes.equals(target, patch.copyApply(source)),
                () -> "source=" + Nodes.inspect(source) + ", target=" + Nodes.inspect(target)
                        + ", patch=" + patch.toJson());
    }

    @Test
    void frontAndMiddleInsertionsAndDeletionsKeepEqualRuns() {
        List<Object> source = list(1, 2, 3, 4, 5);
        List<Object> target = list(0, 1, 2, 9, 3, 4, 5);
        JsonPatch patch = JsonPatch.diff(source, target, MYERS);
        assertEquals(2, patch.size());
        assertEquals(PatchOperation.STD_ADD, op(patch, 0).getOp());
        assertEquals("/0", op(patch, 0).getPath().toString());
        assertEquals("/3", op(patch, 1).getPath().toString());
        assertTrue(JsonPatch.diff(source, target).size() > patch.size());
        assertEquals(JsonPatch.diff(source, target).toJson(), JsonPatch.diff(source, target, INDEXED).toJson());
        assertRoundTrip(source, target, MYERS);
        JsonPatch reverse = JsonPatch.diff(target, source, MYERS);
        assertEquals(2, reverse.size());
        assertEquals(PatchOperation.STD_REMOVE, op(reverse, 0).getOp());
        assertRoundTrip(target, source, MYERS);
        assertEquals(list(1, 2, 3, 4, 5), source);
    }

    @Test
    void pairedUnmatchedElementsRecurseAndKeepPayloadReferences() {
        JsonObject old = JsonObject.of("x", 1, "keep", 2);
        Object replacement = Optional.of(JsonObject.of("a", 9));
        JsonObject changed = JsonObject.of("x", replacement, "keep", 2);
        JsonArray source = JsonArray.of(0, old, 3);
        JsonArray target = JsonArray.of(0, changed, 3);
        JsonPatch patch = JsonPatch.diff(source, target, MYERS);
        assertEquals(1, patch.size());
        assertEquals("/1/x", op(patch, 0).getPath().toString());
        assertEquals(PatchOperation.STD_REPLACE, op(patch, 0).getOp());
        assertSame(replacement, op(patch, 0).getValue());
        assertRoundTrip(source, target, MYERS);
    }

    @Test
    void equalityAnchorsUseObntNotJavaEquals() {
        Object source = Optional.of(list(OptionalInt.of(1), Optional.empty(), 3L));
        Object target = JsonArray.of(1L, null, 3.0);
        assertTrue(JsonPatch.diff(source, target, MYERS).isEmpty());
        Object value = Optional.of(JsonObject.of("x", 8));
        JsonPatch patch = JsonPatch.diff(source, JsonArray.of(value, 1L, null, 3.0), MYERS);
        assertEquals(1, patch.size());
        assertSame(value, op(patch, 0).getValue());
        assertRoundTrip(source, JsonArray.of(value, 1L, null, 3.0), MYERS);
    }

    @Test
    void duplicatesReorderEmptyAndNonRandomAccess() {
        for (List<Object> source : Arrays.asList(list(), list(1, 1, 2), list(3, null, 3, 2))) {
            for (List<Object> target : Arrays.asList(list(), list(2, 1, 1), list(null, 3, 4, 3))) {
                assertRoundTrip(new LinkedList<>(source), target, MYERS);
            }
        }
    }

    @Test
    void randomSmallArraysRoundTripAndAreDeterministic() {
        Random random = new Random(12345);
        for (int i = 0; i < 1000; i++) {
            List<Object> source = list();
            List<Object> target = list();
            int n = random.nextInt(16), m = random.nextInt(16);
            for (int j = 0; j < n; j++) source.add(random.nextInt(5));
            for (int j = 0; j < m; j++) target.add(random.nextInt(5));
            assertRoundTrip(source, target, MYERS);
            assertEquals(JsonPatch.diff(source, target, MYERS).toJson(),
                    JsonPatch.diff(source, target, MYERS).toJson());
        }
    }

    @Test
    void distanceBudgetFallsBackToIndexedWithoutPartialEdits() {
        List<Object> source = list();
        List<Object> target = list();
        for (int i = 0; i < 80; i++) {
            source.add(i);
            target.add(i + 1000);
        }
        assertEquals(JsonPatch.diff(source, target, INDEXED).toJson(),
                JsonPatch.diff(source, target, MYERS).toJson());
        assertRoundTrip(source, target, MYERS);
        assertEquals(JsonPatch.diff(source, list(), INDEXED).toJson(),
                JsonPatch.diff(source, list(), MYERS).toJson());
    }

    @Test
    void snapshotBudgetFallsBackToIndexed() {
        List<Object> source = new ArrayList<>(Collections.nCopies(32769, 1));
        List<Object> target = new ArrayList<>(source);
        target.set(100, 2);
        JsonPatch patch = JsonPatch.diff(source, target, MYERS);
        assertEquals(1, patch.size());
        assertEquals(JsonPatch.diff(source, target, INDEXED).toJson(), patch.toJson());
    }

    @Test
    void fixedArraysAndSetsNeverReceivePositionalInsertOrRemove() {
        for (Patches.ArrayDiff algorithm : Patches.ArrayDiff.values()) {
            int[] source = {1, 2, 3};
            int[] target = {2, 3, 1};
            JsonPatch patch = JsonPatch.diff(source, target, algorithm);
            for (int i = 0; i < patch.size(); i++) {
                assertEquals(PatchOperation.STD_REPLACE, op(patch, i).getOp());
            }
            assertArrayEquals(target, (int[]) patch.copyApply(source));

            Object shorter = Optional.of(new int[]{2, 3});
            JsonPatch resize = JsonPatch.diff(Optional.of(source), shorter, algorithm);
            assertEquals(1, resize.size());
            assertEquals("", op(resize, 0).getPath().toString());
            assertSame(shorter, op(resize, 0).getValue());

            Object set = Optional.of(new LinkedHashSet<>(Arrays.asList(1, 2)));
            assertTrue(JsonPatch.diff(set, list(1L, 2L), algorithm).isEmpty());
            JsonPatch reorder = JsonPatch.diff(set, list(2, 1), algorithm);
            assertEquals(1, reorder.size());
            assertEquals(PatchOperation.STD_REPLACE, op(reorder, 0).getOp());
            assertEquals("", op(reorder, 0).getPath().toString());
        }
    }

    @Test
    void ordinaryObjectDiffAndWrappedCodecObjectsKeepTheirContracts() {
        for (Patches.ArrayDiff algorithm : Patches.ArrayDiff.values()) {
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("remove", 1);
            source.put("change", list(1, 2, 3));
            JsonObject target = JsonObject.of("change", list(0, 1, 2, 3), "add", null);
            assertRoundTrip(source, target, algorithm);
            assertRoundTrip(target, source, algorithm);
            assertRoundTrip(Optional.of(source), Optional.of(target), algorithm);

            Event first = new Event();
            first.when = Instant.ofEpochMilli(1234);
            Event second = new Event();
            second.when = Instant.ofEpochMilli(5678);
            JsonPatch patch = JsonPatch.diff(Optional.of(first), Optional.of(second), algorithm);
            assertEquals(1, patch.size());
            assertEquals("/when", op(patch, 0).getPath().toString());
            assertSame(second.when, op(patch, 0).getValue());
            assertRoundTrip(Optional.of(first), Optional.of(second), algorithm);
        }
    }

    static class Event {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when;
        public int count;
    }

    @Test
    void explicitPropertyCodecEqualityAndPhysicalReplacement() {
        Event source = new Event();
        source.when = Instant.ofEpochMilli(1234);
        Event target = new Event();
        target.when = Instant.ofEpochMilli(5678);
        for (Patches.ArrayDiff algorithm : Patches.ArrayDiff.values()) {
            Map<String, Object> equal = new LinkedHashMap<>();
            equal.put("when", 1234L);
            equal.put("count", 0L);
            assertTrue(Nodes.equals(source, equal));
            assertTrue(JsonPatch.diff(source, equal, algorithm).isEmpty());
            assertTrue(JsonPatch.diff(equal, source, algorithm).isEmpty());
            JsonPatch patch = JsonPatch.diff(source, target, algorithm);
            assertEquals(1, patch.size());
            assertEquals("/when", op(patch, 0).getPath().toString());
            assertSame(target.when, op(patch, 0).getValue());
            assertRoundTrip(source, target, algorithm);

            equal.put("when", source.when);
            assertFalse(Nodes.equals(equal, source));
            JsonPatch cross = JsonPatch.diff(equal, source, algorithm);
            assertEquals(1, cross.size());
            assertEquals("", op(cross, 0).getPath().toString());
            assertSame(source, op(cross, 0).getValue());
            assertRoundTrip(equal, source, algorithm);
        }
    }

    @Test
    void rootNullAndMissingObjectMembersRetainExistingContract() {
        for (Patches.ArrayDiff algorithm : Patches.ArrayDiff.values()) {
            assertEquals(PatchOperation.STD_ADD, op(JsonPatch.diff(null, Optional.empty(), algorithm), 0).getOp());
            assertEquals(PatchOperation.STD_REMOVE, op(JsonPatch.diff(Optional.empty(), null, algorithm), 0).getOp());
            JsonObject source = new JsonObject();
            JsonObject target = JsonObject.of("a/b~c", null);
            JsonPatch patch = JsonPatch.diff(source, target, algorithm);
            assertEquals(1, patch.size());
            assertEquals("/a~1b~0c", op(patch, 0).getPath().toString());
            assertRoundTrip(source, target, algorithm);
            assertRoundTrip(target, source, algorithm);
        }
        assertThrows(NullPointerException.class, () -> JsonPatch.diff(1, 2, null));
    }
}
