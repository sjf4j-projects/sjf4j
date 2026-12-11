package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.PatchException;
import org.sjf4j.path.JsonPointer;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PatchValidationTest {
    @Test
    void missingValueIsNotExplicitNull() {
        for (String op : new String[]{"add", "replace", "test", "ensurePut"}) {
            String missing = "[{\"op\":\"" + op + "\",\"path\":\"/x\"}]";
            assertThrows(PatchException.class, () -> JsonPatch.fromJson(missing));
            JsonPatch bound = Sjf4j.global().fromJson(missing, JsonPatch.class);
            assertThrows(PatchException.class, bound::validate);
            assertThrows(PatchException.class, () -> bound.apply(JsonObject.of("x", null)));

            JsonPatch explicit = JsonPatch.fromJson("[{\"op\":\"" + op
                    + "\",\"path\":\"/x\",\"value\":null}]");
            JsonObject target = JsonObject.of("x", null);
            assertSame(target, explicit.apply(target));
            assertTrue(target.containsKey("x"));
            assertNull(target.getNode("x"));
            assertDoesNotThrow(() -> JsonPatch.fromJson(explicit.toJson()).validate());
        }
    }

    @Test
    void rejectsInvalidDocumentAndRequiredMembersBeforeApplying() {
        for (String json : new String[]{"null", "{}", "[null]", "[1]", "[{}]",
                "[{\"op\":1,\"path\":\"\",\"value\":1}]",
                "[{\"op\":\"add\",\"path\":1,\"value\":1}]",
                "[{\"op\":\"add\",\"value\":1}]",
                "[{\"op\":\"add\",\"path\":null,\"value\":1}]",
                "[{\"op\":\"add\",\"path\":\"invalid\",\"value\":1}]",
                "[{\"op\":\"unknown\",\"path\":\"\"}]",
                "[{\"op\":\"copy\",\"path\":\"\"}]",
                "[{\"op\":\"move\",\"path\":\"\",\"from\":null}]",
                "[{\"op\":\"move\",\"path\":\"\",\"from\":1}]"}) {
            assertThrows(PatchException.class, () -> JsonPatch.fromJson(json), json);
        }
    }

    @Test
    void ignoresUnusedMembersOfStandardOperations() {
        JsonPatch patch = JsonPatch.fromJson("[{\"op\":\"add\",\"path\":\"/x\","
                + "\"value\":1,\"from\":{\"ignored\":true},\"extra\":2}]");
        JsonObject target = new JsonObject();
        patch.apply(target);
        assertEquals(1, target.getInt("x"));
    }

    @Test
    void bindingAndCopyPreservePhysicalPayload() {
        Object payload = Optional.of(JsonObject.of("x", 1));
        PatchOperation operation = new PatchOperation(PatchOperation.STD_ADD,
                JsonPointer.parse("/a"), payload, null);
        operation.validate();
        PatchOperation copy = Sjf4j.global().deepCopy(operation);
        copy.validate();
        assertTrue(copy.getValue() instanceof Optional);
        assertNotSame(payload, copy.getValue());
        JsonObject target = new JsonObject();
        operation.apply(target);
        assertSame(payload, target.getNode("a"));
    }

    @Test
    void validationDoesNotChangeSequentialApplyFailureContract() {
        JsonPatch patch = new JsonPatch();
        patch.add(new PatchOperation(PatchOperation.STD_ADD, JsonPointer.parse("/a"), 1, null));
        patch.add(new PatchOperation(PatchOperation.STD_COPY, JsonPointer.parse("/b"), null, null));
        JsonObject target = new JsonObject();
        assertThrows(PatchException.class, patch::validate);
        assertFalse(target.containsKey("a"));
        assertThrows(PatchException.class, () -> patch.apply(target));
        assertEquals(1, target.getInt("a"));
    }

    @Test
    void registeredCustomOperationsRemainValid() {
        String name = "validation-custom";
        OperationRegistry.register(name, (target, operation) -> operation.getValue());
        JsonPatch patch = JsonPatch.fromJson("[{\"op\":\"" + name
                + "\",\"path\":\"\",\"value\":null}]");
        patch.validate();
        assertNull(patch.apply((Object) null));
    }
}
