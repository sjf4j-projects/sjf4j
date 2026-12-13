package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.PatchException;
import org.sjf4j.patch.DiffStrategy;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.patch.Patches;
import org.sjf4j.path.JsonPointer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PatchObntContractTest {
    private static final Sjf4j JSON = Sjf4j.global();
    private static final ObjectMapper JACKSON = new ObjectMapper();

    public static class Bean {
        public List<Integer> items = new ArrayList<>();
        public Integer count;
    }

    public record RecordWithList(List<Integer> items) {}

    private static void assertRoundTrip(Object source, Object expected) {
        Object original = JSON.deepCopy(source);
        for (DiffStrategy strategy : DiffStrategy.values()) {
            JsonPatch diff = Patches.diff(source, expected, strategy);
            diff.validate();
            Object result = diff.copyApply(source);
            assertTrue(Nodes.equals(expected, result), strategy.name());
            assertTrue(Nodes.equals(original, source));
            assertTrue(Nodes.equals(expected, diff.apply(JSON.deepCopy(source))));
        }
    }

    @Test
    void diffAndCopyApplyAcrossMutableRepresentations() throws Exception {
        String left = "{\"items\":[1,2,3],\"count\":null}";
        String right = "{\"items\":[0,1,3,4],\"count\":5}";
        assertRoundTrip(JSON.fromJson(left, JsonObject.class), JSON.fromJson(right, JsonObject.class));
        assertRoundTrip(JSON.fromJson(left, LinkedHashMap.class), JSON.fromJson(right, LinkedHashMap.class));
        assertRoundTrip(JSON.fromJson(left, Bean.class), JSON.fromJson(right, Bean.class));
        assertRoundTrip(JACKSON.readTree(left), JACKSON.readTree(right));

        Map<String, Object> wrapped = new LinkedHashMap<>();
        wrapped.put("items", Optional.of(new ArrayList<>(List.of(1, 2, 3))));
        wrapped.put("count", Optional.empty());
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("items", Optional.of(new ArrayList<>(List.of(0, 1, 3, 4))));
        expected.put("count", Optional.of(5));
        assertRoundTrip(wrapped, expected);
        assertRoundTrip(JsonArray.of(1, 2, 3), JsonArray.of(0, 1, 3, 4));
        assertRoundTrip(new int[]{1, 2}, new int[]{3, 4});
        assertRoundTrip(new int[]{1, 2}, new int[]{3, 4, 5});
    }

    @Test
    void recordCanPatchMutableChildButNotReplaceComponentInPlace() {
        RecordWithList source = new RecordWithList(new ArrayList<>(List.of(1, 2)));
        RecordWithList expected = new RecordWithList(new ArrayList<>(List.of(1, 3, 4)));
        assertRoundTrip(source, expected);
        JsonPatch replace = JsonPatch.fromJson("[{\"op\":\"replace\",\"path\":\"/items\",\"value\":[4]}]");
        assertThrows(PatchException.class, () -> replace.copyApply(source));
        assertEquals(List.of(1, 2), source.items());
    }

    @Test
    void externalNullAndPhysicalCopyMoveRetainPresence() throws Exception {
        ObjectNode source = (ObjectNode) JACKSON.readTree("{\"nil\":null,\"items\":[{\"x\":1}]}");
        JsonPatch patch = JsonPatch.fromJson("""
                [{"op":"test","path":"/nil","value":null},
                 {"op":"copy","from":"/items/0","path":"/copy"},
                 {"op":"move","from":"/nil","path":"/moved"}]
                """);
        // External writes accept the adapter's physical child representation.
        patch.add(new PatchOperation("replace", JsonPointer.parse("/items/0/x"),
                JACKSON.getNodeFactory().numberNode(2), null));
        ObjectNode result = (ObjectNode) patch.copyApply(source);
        assertNotSame(source, result);
        assertFalse(result.has("nil"));
        assertTrue(result.get("moved").isNull());
        assertEquals(1, result.get("copy").get("x").intValue());
        assertEquals(2, result.get("items").get(0).get("x").intValue());
        assertTrue(source.get("nil").isNull());
        assertFalse(source.has("copy"));
        assertEquals(1, source.get("items").get(0).get("x").intValue());

        JsonPatch missing = JsonPatch.fromJson("[{\"op\":\"test\",\"path\":\"/missing\",\"value\":null}]");
        assertThrows(PatchException.class, () -> missing.apply(source));
        assertSame(result, JsonPatch.fromJson("[{\"op\":\"exist\",\"path\":\"/moved\"}]").apply(result));

        // Binding a patch from ordinary JSON produces a Java scalar, not a
        // Jackson-native value. Mutation does not implicitly convert it.
        JsonPatch rawReplace = JsonPatch.fromJson(
                "[{\"op\":\"replace\",\"path\":\"/items/0/x\",\"value\":2}]");
        rawReplace.validate();
        assertThrows(PatchException.class, () -> rawReplace.copyApply(source));
        assertEquals(1, source.get("items").get(0).get("x").intValue());
    }

    @Test
    void fixedSizeArrayRejectsInsertionAndDiffCanReplaceRoot() {
        int[] source = {1, 2};
        JsonPatch append = JsonPatch.fromJson("[{\"op\":\"add\",\"path\":\"/-\",\"value\":3}]");
        assertThrows(PatchException.class, () -> append.apply(source));
        assertArrayEquals(new int[]{1, 2}, source);
        int[] target = {1, 2, 3};
        JsonPatch diff = Patches.diff(source, target);
        assertArrayEquals(target, (int[]) diff.copyApply(source));
        assertArrayEquals(new int[]{1, 2}, source);
        assertTrue(JsonPointer.parse("").contains(target));
    }

    @Test
    void diffExternalPreservesNumericEqualityAndEscapedPhysicalPaths() throws Exception {
        ObjectNode source = (ObjectNode) JACKSON.readTree(
                "{\"a/b\":[1,{\"~x\":null}],\"0\":0,\"-\":true,\"obsolete\":null}");
        ObjectNode target = (ObjectNode) JACKSON.readTree(
                "{\"a/b\":[1.0,{\"~x\":2},null],\"0\":0.0,\"-\":false,\"new\":null}");
        ObjectNode original = source.deepCopy();
        for (DiffStrategy strategy : DiffStrategy.values()) {
            JsonPatch patch = Patches.diff(source, target, strategy);
            patch.validate();
            assertTrue(Nodes.equals(target, patch.copyApply(source)));
            assertEquals(original, source);
            assertTrue(Nodes.equals(target, patch.apply(source.deepCopy())));
            // A distinct but JSON-equivalent tree must produce no operations.
            assertEquals(0, Patches.diff(
                    JACKSON.readTree("{\"x\":[1,2,null]}"),
                    JACKSON.readTree("{\"x\":[1.0,2.0,null]}"), strategy).size());
        }
    }

    @Test
    void equalExternalRootContainersRetainObntEquality() throws Exception {
        Object arraySource = JACKSON.readTree("[1,{\"b\":2,\"a\":[3]}]");
        Object arrayEqual = JACKSON.readTree("[1.0,{\"a\":[3.0],\"b\":2.00}]");
        Object arrayReordered = JACKSON.readTree("[{\"a\":[3.0],\"b\":2.00},1.0]");

        Object objectSource = JACKSON.readTree("{\"n\":1,\"nested\":{\"x\":[2,3]},\"nil\":null}");
        Object objectEqual = JACKSON.readTree("{\"nil\":null,\"nested\":{\"x\":[2.0,3.00]},\"n\":1.0}");
        Object objectDifferent = JACKSON.readTree("{\"nil\":null,\"nested\":{\"x\":[2.0,4.00]},\"n\":1.0}");

        for (DiffStrategy strategy : DiffStrategy.values()) {
            assertTrue(Patches.diff(arraySource, arrayEqual, strategy).isEmpty(), strategy.name());
            assertFalse(Patches.diff(arraySource, arrayReordered, strategy).isEmpty(), strategy.name());
            assertTrue(Patches.diff(objectSource, objectEqual, strategy).isEmpty(), strategy.name());
            assertFalse(Patches.diff(objectSource, objectDifferent, strategy).isEmpty(), strategy.name());
        }
    }

    @Test
    void externalArrayDiffHandlesEmptyArraysAndTailRemoval() throws Exception {
        assertRoundTrip(JACKSON.readTree("[1,null,3]"), JACKSON.readTree("[]"));
        assertRoundTrip(JACKSON.readTree("[]"), JACKSON.readTree("[1,null,3]"));
        assertRoundTrip(JACKSON.readTree("[1,null,3]"), JACKSON.readTree("[1]"));
    }
}
