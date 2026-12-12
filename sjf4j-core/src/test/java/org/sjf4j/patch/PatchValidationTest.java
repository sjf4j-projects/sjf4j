package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.PatchException;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.path.PathSegment;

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

    @Test
    void programmaticOperationsValidateRequiredFields() {
        JsonPointer root = JsonPointer.parse("");
        PatchOperation[] invalid = {
                new PatchOperation(null, root, null, null),
                new PatchOperation("", root, null, null),
                new PatchOperation("add", null, 1, null),
                new PatchOperation("validation-unregistered", root, null, null),
                new PatchOperation("copy", root, null, null),
                new PatchOperation("move", root, null, null)
        };
        for (PatchOperation operation : invalid) {
            assertThrows(PatchException.class, operation::validate);
            assertThrows(PatchException.class, () -> operation.apply(new JsonObject()));
        }

        PatchOperation explicitNull = new PatchOperation("add", root, null, null);
        explicitNull.validate();
        assertNull(explicitNull.apply(1));
    }

    @Test
    void omittedOptionalValueCanBeReadAndApplied() {
        JsonPatch patch = JsonPatch.fromJson("[{\"op\":\"remove\",\"path\":\"/x\"}]");
        PatchOperation operation = (PatchOperation) patch.getNode(0);
        assertNull(operation.getValue());
        assertNull(operation.getFrom());
        JsonObject source = JsonObject.of("x", 1);
        assertSame(source, patch.apply(source));
        assertFalse(source.containsKey("x"));
    }

    @Test
    void assignedValueCannotBeOverwrittenThroughNodeAccess() {
        JsonPointer valuePath = JsonPointer.parse("/value");
        for (Object value : new Object[]{1, null}) {
            PatchOperation operation = new PatchOperation("add", JsonPointer.parse("/x"), value, null);
            assertThrows(NodeException.class, () -> valuePath.replace(operation, 2));
            assertEquals(value, operation.getValue());
        }
        JsonPatch patch = JsonPatch.fromJson("[{\"op\":\"add\",\"path\":\"/x\",\"value\":null}]");
        PatchOperation bound = (PatchOperation) patch.getNode(0);
        assertThrows(NodeException.class, () -> valuePath.replace(bound, 2));
        assertNull(bound.getValue());
    }

    @Test
    void customOperationCanUseSourceWithoutValue() {
        String name = "validation-custom-source";
        OperationRegistry.register(name, (target, operation) -> {
            assertNull(operation.getValue());
            return operation.getFrom().getNode(target);
        });
        JsonPatch patch = JsonPatch.fromJson("[{\"op\":\"" + name
                + "\",\"path\":\"\",\"from\":\"/x\"}]");
        JsonObject source = JsonObject.of("x", 7);
        assertEquals(7, patch.apply(source));
        assertEquals(7, patch.copyApply(source));
    }

    @Test
    void registryRejectsNullOperationAndPreservesHandlerCause() {
        assertThrows(PatchException.class, () -> OperationRegistry.apply(null, null));
        PatchOperation nonRoot = new PatchOperation("add", JsonPointer.parse("/x"), 1, null);
        assertThrows(PatchException.class, () -> nonRoot.apply(null));

        String name = "validation-custom-failure";
        IllegalStateException failure = new IllegalStateException("handler failure");
        OperationRegistry.register(name, (target, operation) -> { throw failure; });
        PatchOperation operation = new PatchOperation(name, JsonPointer.parse(""), null, null);
        PatchException thrown = assertThrows(PatchException.class, () -> operation.apply(null));
        assertSame(failure, thrown.getCause());
        assertTrue(thrown.getMessage().contains(name));
    }


    @Test
    void rejectsMoveIntoDescendantDuringStructuralValidation() {
        for (String[] pair : new String[][]{
                {"", "/a"}, {"/a", "/a/b"}, {"/a~1b", "/a~1b/c"},
                {"/0", "/0/x"}, {"/-", "/-/x"}, {"/a~0b", "/a~0b/c"}
        }) {
            String json = "[{\"op\":\"move\",\"from\":\"" + pair[0]
                    + "\",\"path\":\"" + pair[1] + "\"}]";
            PatchException parsed = assertThrows(PatchException.class, () -> JsonPatch.fromJson(json));
            assertTrue(parsed.getMessage().contains("proper prefix"));

            JsonPatch bound = Sjf4j.global().fromJson(json, JsonPatch.class);
            assertThrows(PatchException.class, bound::validate);
            PatchOperation operation = (PatchOperation) bound.getNode(0);
            assertThrows(PatchException.class, operation::validate);
            JsonObject source = new JsonObject();
            PatchException applied = assertThrows(PatchException.class, () -> bound.apply(source));
            assertTrue(applied.getMessage().contains("proper prefix"));
            assertTrue(source.isEmpty());
            assertThrows(PatchException.class, () -> bound.copyApply(source));
        }

        JsonPointer typedName = JsonPointer.fromLast(new PathSegment.Name(PathSegment.Root.INSTANCE, "0"));
        PatchOperation mixed = new PatchOperation("move", JsonPointer.parse("/0/x"), null, typedName);
        assertThrows(PatchException.class, mixed::validate);
    }

    @Test
    void moveValidationDoesNotRejectEqualOrUnrelatedTokens() {
        for (String[] pair : new String[][]{
                {"", ""}, {"/a", "/a"}, {"/a", "/ab/x"}, {"/a", "/a~1b/x"},
                {"/01", "/1/x"}, {"/a/b", "/a"}, {"/a", ""}
        }) {
            PatchOperation operation = new PatchOperation("move", JsonPointer.parse(pair[1]), null,
                    JsonPointer.parse(pair[0]));
            assertDoesNotThrow(operation::validate);
        }

        JsonPatch same = JsonPatch.fromJson("[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/a\"}]");
        JsonObject source = JsonObject.of("a", null);
        assertSame(source, same.apply(source));
        assertThrows(PatchException.class, () -> same.apply(new JsonObject()));
        JsonPatch childToRoot = JsonPatch.fromJson("[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"\"}]");
        assertNull(childToRoot.apply(source));
    }

}
