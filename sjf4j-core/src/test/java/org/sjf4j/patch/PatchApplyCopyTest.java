package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.PatchException;
import org.sjf4j.path.JsonPointer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PatchApplyCopyTest {

    private static PatchOperation op(String name, String path, Object value) {
        return new PatchOperation(name, JsonPointer.parse(path), value, null);
    }

    @Test
    void copiesTargetAndEachPayloadWithoutChangingInPlaceContract() {
        JsonObject payload = JsonObject.of("x", 1);
        JsonObject source = JsonObject.of("original", JsonObject.of("x", 0),
                "replace", JsonObject.of("x", -1));
        JsonPatch patch = new JsonPatch();
        patch.add(op(PatchOperation.STD_ADD, "/added", payload));
        patch.add(op(PatchOperation.STD_REPLACE, "/replace", payload));
        patch.add(op(PatchOperation.EXT_ENSURE_PUT, "/ensured", payload));
        patch.add(op(PatchOperation.STD_REPLACE, "/added/x", 2));
        patch.add(op(PatchOperation.STD_REPLACE, "/original/x", 3));

        JsonObject result = (JsonObject) patch.applyCopy(source);
        assertNotSame(source, result);
        assertEquals(2, result.getJsonObject("added").getInt("x"));
        assertEquals(1, result.getJsonObject("replace").getInt("x"));
        assertEquals(1, result.getJsonObject("ensured").getInt("x"));
        assertEquals(3, result.getJsonObject("original").getInt("x"));
        assertEquals(0, source.getJsonObject("original").getInt("x"));
        assertEquals(-1, source.getJsonObject("replace").getInt("x"));
        assertFalse(source.containsKey("added"));
        assertFalse(source.containsKey("ensured"));
        assertEquals(1, payload.getInt("x"));
        assertNotSame(payload, result.getNode("replace"));
        assertNotSame(result.getNode("replace"), result.getNode("ensured"));
        assertTrue(Nodes.equals(result, patch.applyCopy(source)));

        JsonPatch inPlace = new JsonPatch();
        inPlace.add(op(PatchOperation.STD_ADD, "/a", payload));
        assertSame(source, inPlace.apply(source));
        assertSame(payload, source.getNode("a"));
    }

    @Test
    void rootReplacementAndRemovalUseReturnedRoot() {
        JsonObject payload = JsonObject.of("x", 1);
        JsonPatch patch = new JsonPatch();
        patch.add(op(PatchOperation.STD_ADD, "", payload));
        patch.add(op(PatchOperation.STD_REPLACE, "/x", 2));
        JsonObject result = (JsonObject) patch.applyCopy(null);
        assertNotSame(payload, result);
        assertEquals(2, result.getInt("x"));
        assertEquals(1, payload.getInt("x"));

        patch.add(op(PatchOperation.STD_REMOVE, "", null));
        assertNull(patch.applyCopy(null));
        assertEquals(1, payload.getInt("x"));

        for (String name : new String[]{PatchOperation.STD_REPLACE, PatchOperation.EXT_ENSURE_PUT}) {
            JsonPatch root = new JsonPatch();
            root.add(op(name, "", payload));
            assertNotSame(payload, root.applyCopy(null));
            assertTrue(Nodes.equals(payload, root.applyCopy(null)));
        }
    }

    @Test
    void failureDoesNotMutateSourceOrPatchPayload() {
        JsonObject source = JsonObject.of("x", 1);
        JsonObject payload = JsonObject.of("y", 2);
        JsonPatch patch = new JsonPatch();
        patch.add(op(PatchOperation.STD_ADD, "/a", payload));
        patch.add(op(PatchOperation.STD_REPLACE, "/a/y", 3));
        patch.add(op(PatchOperation.STD_REPLACE, "/x", 4));
        patch.add(op(PatchOperation.STD_TEST, "/x", 99));
        assertThrows(PatchException.class, () -> patch.applyCopy(source));
        assertFalse(source.containsKey("a"));
        assertEquals(1, source.getInt("x"));
        assertEquals(2, payload.getInt("y"));
    }

    @Test
    void diffPayloadAndTargetGraphStayDetached() {
        JsonObject source = new JsonObject();
        JsonObject expected = JsonObject.of("a", JsonObject.of("x", 1));
        JsonPatch patch = JsonPatch.diff(source, expected);
        JsonObject result = (JsonObject) patch.applyCopy(source);
        assertTrue(Nodes.equals(expected, result));
        result.getJsonObject("a").put("x", 9);
        assertEquals(1, expected.getJsonObject("a").getInt("x"));
        assertTrue(Nodes.equals(expected, patch.applyCopy(source)));
        assertTrue(source.isEmpty());
    }

    @Test
    void preservesOptionalAndNativeContainers() {
        List<Object> list = new ArrayList<>();
        list.add("a");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("list", Optional.of(list));
        Optional<JsonObject> payload = Optional.of(JsonObject.of("x", 1));
        JsonPatch patch = new JsonPatch();
        patch.add(op(PatchOperation.STD_ADD, "/list/-", payload));
        Object root = patch.applyCopy(source);
        assertInstanceOf(LinkedHashMap.class, root);
        Object wrapped = ((Map<?, ?>) root).get("list");
        assertInstanceOf(Optional.class, wrapped);
        List<?> copied = (List<?>) ((Optional<?>) wrapped).get();
        assertNotSame(list, copied);
        assertEquals(1, list.size());
        assertEquals(2, copied.size());
        assertInstanceOf(Optional.class, copied.get(1));
        assertNotSame(payload.get(), ((Optional<?>) copied.get(1)).get());
    }

    @Test
    void missingValueRemainsInvalidOnCopyApply() {
        JsonPatch patch = Sjf4j.global().fromJson("[{\"op\":\"add\",\"path\":\"/a\"}]", JsonPatch.class);
        assertThrows(PatchException.class, () -> patch.applyCopy(new JsonObject()));
    }

    @Test
    void emptyPatchStillCopiesTheTarget() {
        JsonObject source = JsonObject.of("x", 1);
        Object result = new JsonPatch().applyCopy(source);
        assertNotSame(source, result);
        assertTrue(Nodes.equals(source, result));
        assertNull(new JsonPatch().applyCopy(null));
    }

    @Test
    void registeredCustomHandlerReceivesCopiedPayload() {
        String name = "copy-apply-custom";
        OperationRegistry.register(name, (target, operation) -> operation.getValue());
        JsonObject payload = JsonObject.of("x", 1);
        JsonPatch patch = new JsonPatch();
        patch.add(op(name, "", payload));
        Object result = patch.applyCopy(null);
        assertNotSame(payload, result);
        assertTrue(Nodes.equals(payload, result));
        assertSame(payload, patch.apply((Object) null));
    }
}
