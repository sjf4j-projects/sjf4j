package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.NodeException;
import org.sjf4j.fixture.NodesBeanFixture.Bean;
import org.sjf4j.path.JsonPointer;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatchesSemanticsTest {

    @Test
    void testMergePatchCanReplaceRootWithScalar() {
        Object result = Patches.mergePatch(JsonObject.of("a", 1), 7);

        assertEquals(7, result);
    }

    @Test
    void testMergePatchCanReplaceRootWithNull() {
        Object result = Patches.mergePatch(JsonObject.of("a", 1), null);

        assertNull(result);
    }

    @Test
    void testMergePatchCanReplaceRootWithArray() {
        Object result = Patches.mergePatch(JsonObject.of("a", 1), JsonArray.of(1, 2, 3));

        assertTrue(result instanceof JsonArray);
        assertEquals(3, ((JsonArray) result).size());
    }

    @Test
    void testMergePatchTreatsNonObjectTargetAsEmptyObject() {
        Object result = Patches.mergePatch(1, JsonObject.of("a", 1, "b", JsonObject.of("c", 2)));

        assertTrue(result instanceof JsonObject);
        JsonObject object = (JsonObject) result;
        assertEquals(1, object.getInt("a"));
        assertEquals(2, object.getJsonObject("b").getInt("c"));
    }

    @Test
    void testMergePatchRemovesExplicitNullMemberEvenWhenTargetValueIsNull() {
        JsonObject target = JsonObject.of("a", null, "b", 1);

        Object result = Patches.mergePatch(target, JsonObject.of("a", null));

        assertSame(target, result);
        assertFalse(target.containsKey("a"));
        assertEquals(1, target.getInt("b"));
    }

    @Test
    void testMergePatchReplacesNonObjectMemberWithMergedObject() {
        JsonObject target = JsonObject.of("a", 1);

        Object result = Patches.mergePatch(target, JsonObject.of("a", JsonObject.of("b", 2)));

        assertSame(target, result);
        assertEquals(2, target.getJsonObject("a").getInt("b"));
    }

    @Test
    void testStaticMergePatchReturnsReplacedRoot() {
        JsonObject target = JsonObject.of("a", 1);

        Object result = Patches.mergePatch(target, JsonArray.of(1, 2, 3));
    
        assertTrue(result instanceof JsonArray);
        assertEquals(3, ((JsonArray) result).size());
    }

    @Test
    void mergePatchUsesJsonNullAndPreservesExistingWrappedObjects() {
        JsonObject child = JsonObject.of("old", OptionalInt.of(1), "remove", 2);
        Object wrappedChild = Optional.of(Optional.of(child));
        JsonObject target = JsonObject.of("child", wrappedChild, "remove", Optional.empty());
        Object wrappedTarget = Optional.of(target);
        Object replacement = OptionalInt.of(9);
        Object patch = Optional.of(JsonObject.of("child",
                Optional.of(JsonObject.of("old", replacement, "remove", OptionalLong.empty())),
                "remove", Optional.of(Optional.empty())));

        assertSame(wrappedTarget, Patches.mergePatch(wrappedTarget, patch));
        assertSame(wrappedChild, target.getNode("child"));
        assertSame(replacement, child.getNode("old"));
        assertFalse(child.containsKey("remove"));
        assertFalse(target.containsKey("remove"));

        Object empty = Optional.empty();
        assertSame(empty, Patches.mergePatch(wrappedTarget, empty));
        Object array = Optional.of(JsonArray.of(1, 2));
        assertSame(array, Patches.mergePatch(wrappedTarget, array));
    }

    @Test
    void mergePatchCreatesObjectForLogicallyNullTarget() {
        Object result = Patches.mergePatch(Optional.empty(), Optional.of(JsonObject.of("x", OptionalInt.of(1))));
        assertTrue(result instanceof JsonObject);
        assertEquals(OptionalInt.of(1), ((JsonObject) result).getNode("x"));
    }

    @Test
    void diffComparesJsonValuesButPreservesReplacementPayloads() {
        Object equalSource = Optional.of(JsonObject.of("x", OptionalInt.of(1), "nil", Optional.empty()));
        Object equalTarget = JsonObject.of("x", 1, "nil", null);
        assertEquals(0, Patches.diff(equalSource, equalTarget).size());

        JsonObject child = JsonObject.of("x", OptionalInt.of(1));
        Object source = Optional.of(child);
        Object replacement = Optional.of(OptionalLong.of(2));
        Object target = Optional.of(JsonObject.of("x", replacement));
        JsonPatch patch = JsonPatch.diff(source, target);
        assertEquals(1, patch.size());
        assertSame(source, patch.apply(source));
        assertSame(replacement, child.getNode("x"));

        assertEquals(0, Patches.diff(OptionalInt.empty(), OptionalLong.empty()).size());
        JsonPatch rootPatch = JsonPatch.diff(Optional.empty(), replacement);
        assertSame(replacement, rootPatch.apply(Optional.empty()));
    }

    @Test
    void jsonPatchCopyAndMovePreserveWrappedValues() {
        JsonObject child = JsonObject.of("x", OptionalInt.of(1));
        Object wrapped = Optional.of(Optional.of(child));
        JsonObject object = JsonObject.of("source", wrapped, "empty", OptionalLong.empty());
        Object target = Optional.of(object);

        JsonPatch patch = new JsonPatch();
        patch.add(new PatchOperation(PatchOperation.STD_COPY,
                JsonPointer.parse("/copy"), null, JsonPointer.parse("/source")));
        patch.add(new PatchOperation(PatchOperation.STD_MOVE,
                JsonPointer.parse("/moved"), null, JsonPointer.parse("/source")));
        patch.add(new PatchOperation(PatchOperation.STD_MOVE,
                JsonPointer.parse("/emptyMoved"), null, JsonPointer.parse("/empty")));
        patch.add(new PatchOperation(PatchOperation.STD_TEST,
                JsonPointer.parse("/moved/x"), 1, null));
        patch.add(new PatchOperation(PatchOperation.STD_TEST,
                JsonPointer.parse("/emptyMoved"), null, null));

        assertSame(target, patch.apply(target));
        assertFalse(object.containsKey("source"));
        assertFalse(object.containsKey("empty"));
        assertSame(wrapped, object.getNode("moved"));
        assertEquals(OptionalLong.empty(), object.getNode("emptyMoved"));
        Optional<?> copy = (Optional<?>) object.getNode("copy");
        JsonObject copiedChild = (JsonObject) ((Optional<?>) copy.get()).get();
        assertNotSame(child, copiedChild);
        copiedChild.put("x", 2);
        assertEquals(OptionalInt.of(1), child.getNode("x"));
    }

    @Test
    void testMergePatchFailsWhenRemovingPojoProperty() {
        Bean target = new Bean();
        target.setName("han");
        target.setCount(1);

        NodeException e = assertThrows(NodeException.class,
                () -> Patches.mergePatch(target, JsonObject.of("name", null)));

        assertTrue(e.getMessage().contains("cannot remove field 'name'"));
        assertEquals("han", target.getName());
        assertEquals(1, target.getCount());
    }
}
