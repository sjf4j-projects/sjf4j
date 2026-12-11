package org.sjf4j.patch;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.NodeException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Slf4j
public class PatchesTest {


    @SuppressWarnings("unchecked")
    @Test
    public void testMergeOverwriteAndDeepCopy() {
        Map<String, Object> target = new HashMap<>();
        target.put("a", 1);
        target.put("b", new HashMap<>(Collections.singletonMap("x", 10)));

        Map<String, Object> patch = new HashMap<>();
        patch.put("a", 2);
        patch.put("b", new HashMap<>(Collections.singletonMap("y", 20)));
        patch.put("c", 3);

        // indexed merge with overwrite, no deep copy
        Patches.indexedMerge(target, patch, true, false);

        assertEquals(2, target.get("a"));
        Map<String, Object> b = (Map<String, Object>) target.get("b");
        assertEquals(10, b.get("x"));
        assertEquals(20, b.get("y"));
        assertEquals(3, target.get("c"));
    }

    @Test
    public void testMergeWithoutOverwrite() {
        Map<String, Object> target = new HashMap<>();
        target.put("a", 1);

        Map<String, Object> patch = new HashMap<>();
        patch.put("a", 2);  // should not overwrite
        patch.put("b", 3);

        Patches.indexedMerge(target, patch, false, false);

        assertEquals(1, target.get("a"));
        assertEquals(3, target.get("b"));
    }

    @Test
    public void testMergeArray() {
        List<Object> target = new ArrayList<>(Arrays.asList(1, 2, 3));
        List<Object> patch = new ArrayList<>(Arrays.asList(10, 20, 30));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Arrays.asList(10, 20, 30), target);
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testMergeNestedArrayAndObject() {
        Map<String, Object> target = new HashMap<>();
        target.put("arr", new ArrayList<>(Arrays.asList(
                new HashMap<>(Collections.singletonMap("x", 1)),
                new HashMap<>(Collections.singletonMap("y", 2))
        )));

        Map<String, Object> patch = new HashMap<>();
        patch.put("arr", new ArrayList<>(Arrays.asList(
                new HashMap<>(Collections.singletonMap("y", 10)),
                new HashMap<>(Collections.singletonMap("z", 20))
        )));

        Patches.indexedMerge(target, patch, true, false);

        List<Map<String, Object>> arr = (List<Map<String, Object>>) target.get("arr");
        assertEquals(2, arr.size());
        assertEquals(10, arr.get(0).get("y"));
        assertEquals(20, arr.get(1).get("z"));
    }

    @Test
    public void testMergePatchDeletesAndArrayReplace() {
        Map<String, Object> target = new HashMap<>();
        target.put("a", 1);
        target.put("b", null);
        target.put("c", new ArrayList<>(Arrays.asList(1, 2, 3)));

        Map<String, Object> patch = new HashMap<>();
        patch.put("a", null);  // delete key
        patch.put("c", new ArrayList<>(Arrays.asList(10, 20)));  // replace array
        patch.put("d", 5);

        Patches.mergePatch(target, patch);

        assertFalse(target.containsKey("a"));  // deleted
        assertNull(target.get("b"));  // unchanged, null is valid target value
        assertEquals(Arrays.asList(10, 20), target.get("c"));  // replaced
        assertEquals(5, target.get("d"));
    }


    @Test
    public void testMergePatchNested() {
        Map<String, Object> target = new HashMap<>();
        target.put("obj", JsonObject.of("x", 1, "y", 2));

        Map<String, Object> patch = new HashMap<>();
        patch.put("obj", JsonObject.of("x", 10, "z", 3));

        Patches.mergePatch(target, patch);

        JsonObject obj = (JsonObject) target.get("obj");
        assertEquals(10, obj.getInt("x"));  // merged
        assertEquals(2, obj.getInt("y"));   // preserved
        assertEquals(3, obj.getInt("z"));   // added
    }

    @Test
    public void testIndexedMergeSkipsNullArrayElements() {
        List<Object> target = new ArrayList<>(Arrays.asList(1, 2, 3));
        List<Object> patch = new ArrayList<>(Arrays.asList(null, 20, 30));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Arrays.asList(1, 20, 30), target);
    }

    @Test
    public void testIndexedMergeTruncatesArrayWhenPatchEndsWithNull() {
        List<Object> target = new ArrayList<>(Arrays.asList(9, 8, 7, 6));
        List<Object> patch = new ArrayList<>(Arrays.asList(1, 2, null));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Arrays.asList(1, 2), target);
    }

    @Test
    public void testIndexedMergeCanSkipAndThenTruncateArrayTail() {
        List<Object> target = new ArrayList<>(Arrays.asList(9, 8, 7, 6));
        List<Object> patch = new ArrayList<>(Arrays.asList(null, 2, null));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Arrays.asList(9, 2), target);
    }

    @Test
    public void testIndexedMergeSingleNullClearsArray() {
        List<Object> target = new ArrayList<>(Arrays.asList(9, 8, 7));
        List<Object> patch = new ArrayList<>(Collections.singletonList(null));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Collections.emptyList(), target);
    }

    @Test
    public void testIndexedMergeAssignsTrailingNullArrayPatchWithoutSentinelToNonArrayTarget() {
        Map<String, Object> target = new HashMap<>();
        Map<String, Object> patch = new HashMap<>();
        patch.put("arr", new ArrayList<>(Arrays.asList(1, 2, null)));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(Arrays.asList(1, 2), target.get("arr"));
        assertEquals(Arrays.asList(1, 2, null), patch.get("arr"));
    }

    @Test
    public void indexedMergeNormalizesWrappedArrayWithoutMutatingPatch() {
        Map<String, Object> child = new HashMap<>();
        child.put("x", 1);
        List<Object> array = new ArrayList<>(Arrays.asList(child, OptionalInt.of(2), Optional.empty()));
        Optional<Optional<List<Object>>> wrapped = Optional.of(Optional.of(array));
        Map<String, Object> patch = Collections.singletonMap("array", wrapped);
        Map<String, Object> target = new HashMap<>();

        Patches.indexedMerge(target, patch, true, false);

        Optional<?> result = (Optional<?>) target.get("array");
        List<?> contents = (List<?>) ((Optional<?>) result.get()).get();
        assertNotSame(wrapped, result);
        assertNotSame(array, contents);
        assertEquals(Arrays.asList(child, OptionalInt.of(2)), contents);
        assertSame(child, contents.get(0));
        assertEquals(Arrays.asList(child, OptionalInt.of(2), Optional.empty()), array);

        Map<String, Object> deepTarget = new HashMap<>();
        Patches.indexedMerge(deepTarget, patch, true, true);
        Optional<?> deepResult = (Optional<?>) deepTarget.get("array");
        List<?> deepContents = (List<?>) ((Optional<?>) deepResult.get()).get();
        assertEquals(contents, deepContents);
        assertNotSame(child, deepContents.get(0));
        assertEquals(3, array.size());

        List<Object> arrayTarget = new ArrayList<>(Collections.singletonList(0));
        Patches.indexedMerge(arrayTarget, Collections.singletonList(wrapped), true, false);
        Optional<?> assigned = (Optional<?>) arrayTarget.get(0);
        List<?> assignedContents = (List<?>) ((Optional<?>) assigned.get()).get();
        assertEquals(contents, assignedContents);
        assertNotSame(array, assignedContents);
        assertSame(child, assignedContents.get(0));
        assertEquals(3, array.size());
    }

    @Test
    public void indexedMergePreservesWrappedContainersAndUsesLogicalNullSentinels() {
        List<Object> target = new ArrayList<>(Arrays.asList(1, 2, 3, 4));
        Object wrappedTarget = Optional.of(Optional.of(target));
        List<Object> patch = Arrays.asList(OptionalInt.empty(), OptionalInt.of(8),
                Optional.of(OptionalLong.empty()));
        Patches.indexedMerge(wrappedTarget, Optional.of(patch), true, false);
        assertEquals(Arrays.asList(1, OptionalInt.of(8)), target);
        assertEquals(3, patch.size());

        Map<String, Object> targetObject = new HashMap<>();
        targetObject.put("empty", Optional.empty());
        targetObject.put("present", OptionalInt.of(1));
        Map<String, Object> patchObject = new HashMap<>();
        patchObject.put("empty", OptionalInt.of(2));
        patchObject.put("present", OptionalInt.of(3));
        patchObject.put("newNull", OptionalLong.empty());
        Patches.indexedMerge(Optional.of(targetObject), Optional.of(patchObject), false, false);
        assertSame(patchObject.get("empty"), targetObject.get("empty"));
        assertEquals(OptionalInt.of(1), targetObject.get("present"));
        assertSame(patchObject.get("newNull"), targetObject.get("newNull"));
    }

    @Test
    public void indexedMergeSharesUnmodifiedWrappedArrayWhenDeepCopyIsDisabled() {
        Object wrapped = Optional.of(new ArrayList<>(Arrays.asList(OptionalInt.of(1), 2)));
        Map<String, Object> target = new HashMap<>();
        Patches.indexedMerge(target, Collections.singletonMap("array", wrapped), true, false);
        assertSame(wrapped, target.get("array"));
    }

    @Test
    public void testIndexedMergeRejectsTruncationForFixedSizeJavaArray() {
        int[] target = {9, 8, 7};
        List<Object> patch = new ArrayList<>(Arrays.asList(1, 2, null));

        NodeException e = assertThrows(NodeException.class,
                () -> Patches.indexedMerge(target, patch, true, false));

        assertTrue(e.getMessage().contains("cannot remove at index 2 from Java array"));
        assertEquals(1, target[0]);
        assertEquals(2, target[1]);
        assertEquals(7, target[2]);
    }

    @Test
    public void testIndexedMergeReturnsEarlyForNullArguments() {
        Map<String, Object> target = new HashMap<>();
        target.put("a", 1);
        Map<String, Object> patch = new HashMap<>();
        patch.put("a", 2);

        Patches.indexedMerge(null, patch, true, false);
        Patches.indexedMerge(target, null, true, false);

        assertEquals(1, target.get("a"));
        assertEquals(2, patch.get("a"));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testIndexedMergeWithoutOverwriteFillsNullButPreservesShapes() {
        Map<String, Object> target = new HashMap<>();
        target.put("object", 1);
        target.put("array", 2);
        target.put("nullObject", null);
        target.put("nullArray", null);
        Map<String, Object> patch = new HashMap<>();
        patch.put("object", new HashMap<>(Collections.singletonMap("x", 1)));
        patch.put("array", new ArrayList<>(Arrays.asList(1, 2)));
        patch.put("nullObject", new HashMap<>(Collections.singletonMap("x", 1)));
        patch.put("nullArray", new ArrayList<>(Arrays.asList(1, 2)));

        Patches.indexedMerge(target, patch, false, false);

        assertEquals(1, target.get("object"));
        assertEquals(2, target.get("array"));
        assertEquals(1, ((Map<String, Object>) target.get("nullObject")).get("x"));
        assertEquals(Arrays.asList(1, 2), target.get("nullArray"));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testIndexedMergeWithOverwriteReplacesMismatchedShapes() {
        Map<String, Object> target = new HashMap<>();
        target.put("object", 1);
        target.put("array", 2);
        Map<String, Object> patch = new HashMap<>();
        patch.put("object", new HashMap<>(Collections.singletonMap("x", 1)));
        patch.put("array", new ArrayList<>(Arrays.asList(1, 2)));

        Patches.indexedMerge(target, patch, true, false);

        assertEquals(1, ((Map<String, Object>) target.get("object")).get("x"));
        assertEquals(Arrays.asList(1, 2), target.get("array"));
    }

    @Test
    public void testIndexedMergeAppendsLongerArrayPatchAndLeavesEmptyPatchUntouched() {
        List<Object> target = new ArrayList<>(Collections.singletonList(1));

        Patches.indexedMerge(target, new ArrayList<>(Arrays.asList(2, 3, 4)), true, false);
        assertEquals(Arrays.asList(2, 3, 4), target);

        Patches.indexedMerge(target, new ArrayList<>(), true, false);
        assertEquals(Arrays.asList(2, 3, 4), target);
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testIndexedMergeArrayWithoutOverwriteFillsNullButPreservesOtherShapes() {
        Map<String, Object> objectPatch = new HashMap<>(Collections.singletonMap("x", 1));
        List<Object> arrayPatch = new ArrayList<>(Arrays.asList(7, 8));
        List<Object> target = new ArrayList<>(Arrays.asList(1, null, 2, null, 3, null));
        List<Object> patch = new ArrayList<>(Arrays.asList(
                objectPatch, objectPatch, arrayPatch, arrayPatch, 5, 6));

        Patches.indexedMerge(target, patch, false, false);

        assertEquals(1, target.get(0));
        assertSame(objectPatch, target.get(1));
        assertEquals(2, target.get(2));
        assertSame(arrayPatch, target.get(3));
        assertEquals(3, target.get(4));
        assertEquals(6, target.get(5));
        assertEquals(1, ((Map<String, Object>) target.get(1)).get("x"));
        assertEquals(Arrays.asList(7, 8), target.get(3));
    }

    @Test
    void indexedMergeRootMismatchDoesNotReplaceRoot() {
        Map<String, Object> object = new HashMap<>(Collections.singletonMap("a", 1));
        List<Object> array = new ArrayList<>(Collections.singletonList(2));
        Patches.indexedMerge(object, array, true, true);
        Patches.indexedMerge(array, object, true, true);
        Patches.indexedMerge(object, 3, true, true);
        Patches.indexedMerge(3, object, true, true);
        Patches.indexedMerge(Optional.empty(), array, true, true);
        assertEquals(Collections.singletonMap("a", 1), object);
        assertEquals(Collections.singletonList(2), array);
    }

    @Test
    void indexedMergeAssignsNullObjectMembersAndPreservesNonNullWithoutOverwrite() {
        Map<String, Object> target = new HashMap<>(Collections.singletonMap("keep", 1));
        Map<String, Object> patch = new HashMap<>();
        patch.put("keep", null);
        patch.put("missing", null);
        Patches.indexedMerge(target, patch, false, true);
        assertEquals(1, target.get("keep"));
        assertTrue(target.containsKey("missing"));
        assertNull(target.get("missing"));
        Patches.indexedMerge(target, patch, true, true);
        assertTrue(target.containsKey("keep"));
        assertNull(target.get("keep"));
    }

    @Test
    void indexedMergeDoesNotCreateHolesBeyondArrayLength() {
        List<Object> target = new ArrayList<>(Collections.singletonList(1));
        Patches.indexedMerge(target, Arrays.asList(2, null, null), true, false);
        assertEquals(Collections.singletonList(2), target);
        assertThrows(NodeException.class, () ->
                Patches.indexedMerge(target, Arrays.asList(3, null, 4), true, false));
        assertEquals(Collections.singletonList(3), target);
    }

    @Test
    void indexedMergeTruncatesEvenWithoutOverwriteAndNeverExtendsForSentinel() {
        List<Object> target = new ArrayList<>(Arrays.asList(1, 2, 3));
        Patches.indexedMerge(target, Arrays.asList(9, null), false, true);
        assertEquals(Collections.singletonList(1), target);
        Patches.indexedMerge(target, Arrays.asList(9, null, null), false, true);
        assertEquals(Collections.singletonList(1), target);
    }

    @Test
    void indexedMergeRecursesIntoExistingContainersWithoutReplacingThem() {
        Map<String, Object> child = new HashMap<>(Collections.singletonMap("keep", 1));
        Map<String, Object> incoming = new HashMap<>();
        incoming.put("keep", 9);
        incoming.put("new", 2);
        List<Object> array = new ArrayList<>(Collections.singletonList(child));
        Map<String, Object> object = new HashMap<>(Collections.singletonMap("child", child));
        Patches.indexedMerge(object, Collections.singletonMap("child", incoming), false, true);
        Patches.indexedMerge(array, Collections.singletonList(incoming), false, true);
        assertSame(child, object.get("child"));
        assertSame(child, array.get(0));
        assertEquals(1, child.get("keep"));
        assertEquals(2, child.get("new"));
    }

    @Test
    void indexedMergeTreatsNewContainerAsValueNotRecursivePatch() {
        List<Object> nested = new ArrayList<>(Arrays.asList(1, null));
        Map<String, Object> incoming = new HashMap<>(Collections.singletonMap("array", nested));
        Map<String, Object> target = new HashMap<>();
        Patches.indexedMerge(target, Collections.singletonMap("object", incoming), true, false);
        assertSame(incoming, target.get("object"));
        assertEquals(Arrays.asList(1, null), nested);
        Map<String, Object> copied = new HashMap<>();
        Patches.indexedMerge(copied, Collections.singletonMap("object", incoming), true, true);
        Map<?, ?> copiedObject = (Map<?, ?>) copied.get("object");
        assertNotSame(incoming, copiedObject);
        assertNotSame(nested, copiedObject.get("array"));
        assertEquals(Arrays.asList(1, null), copiedObject.get("array"));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testIndexedMergeDeepCopyControlsAssignedContainerAliasing() {
        Map<String, Object> patch = new HashMap<>();
        Map<String, Object> nested = new HashMap<>();
        nested.put("x", 1);
        patch.put("nested", nested);
        Map<String, Object> copiedTarget = new HashMap<>();
        Map<String, Object> sharedTarget = new HashMap<>();

        Patches.indexedMerge(copiedTarget, patch, true, true);
        Patches.indexedMerge(sharedTarget, patch, true, false);
        nested.put("x", 2);

        assertEquals(1, ((Map<String, Object>) copiedTarget.get("nested")).get("x"));
        assertSame(nested, sharedTarget.get("nested"));
        assertEquals(2, ((Map<String, Object>) sharedTarget.get("nested")).get("x"));
    }

}
