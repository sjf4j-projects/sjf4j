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
            PatchOperation missingOperation = (PatchOperation) bound.getNode(0);
            assertThrows(PatchException.class, missingOperation::getValue);
            assertThrows(RuntimeException.class, () -> Sjf4j.global().deepCopy(missingOperation));
            assertThrows(PatchException.class, () -> bound.copyApply(JsonObject.of("x", null)));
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


    @Test
    void irrelevantBuiltInFieldsAreDiscardedInAllConstructionPaths() {
        JsonPointer path = JsonPointer.parse("/x");
        JsonPointer from = JsonPointer.parse("/source");
        Object payload = JsonObject.of("ignored", true);
        for (String name : new String[]{"remove", "copy", "move", "exist"}) {
            boolean usesFrom = name.equals("copy") || name.equals("move");
            PatchOperation direct = new PatchOperation(name, path, payload, from);
            assertNull(direct.getValue());
            assertEquals(usesFrom ? from : null, direct.getFrom());

            JsonPatch parsed = JsonPatch.fromJson("[{\"op\":\"" + name
                    + "\",\"path\":\"/x\",\"from\":\"/source\",\"value\":{\"ignored\":true}}]");
            PatchOperation operation = (PatchOperation) parsed.getNode(0);
            assertNull(operation.getValue());
            assertEquals(direct.getFrom(), operation.getFrom());
            PatchOperation copied = Sjf4j.global().deepCopy(direct);
            assertNull(copied.getValue());
            assertEquals(direct.getFrom(), copied.getFrom());
            PatchOperation roundTrip = (PatchOperation) JsonPatch.fromJson(parsed.toJson()).getNode(0);
            assertNull(roundTrip.getValue());
            assertEquals(direct.getFrom(), roundTrip.getFrom());

            JsonObject target = JsonObject.of("x", 1, "source", 2);
            JsonObject result = (JsonObject) parsed.copyApply(target);
            assertEquals(1, target.getNode("x"));
            if (name.equals("remove")) {
                assertFalse(result.containsKey("x"));
            } else if (usesFrom) {
                assertEquals(2, result.getNode("x"));
                assertEquals(!name.equals("move"), result.containsKey("source"));
            } else {
                assertEquals(1, result.getNode("x"));
            }
        }

        for (String name : new String[]{"add", "replace", "test", "ensurePut"}) {
            PatchOperation direct = new PatchOperation(name, path, payload, from);
            assertSame(payload, direct.getValue());
            assertNull(direct.getFrom());
            JsonPatch parsed = JsonPatch.fromJson("[{\"op\":\"" + name
                    + "\",\"path\":\"/x\",\"from\":{\"not\":\"a pointer\"},\"value\":null}]");
            PatchOperation operation = (PatchOperation) parsed.getNode(0);
            assertNull(operation.getFrom());
            assertNull(operation.getValue());
        }
    }

    @Test
    void customOperationsRetainBothOptionalFields() {
        String name = "validation-custom-both-fields";
        OperationRegistry.register(name, (target, operation) -> operation.getValue());
        JsonPointer from = JsonPointer.parse("/source");
        JsonObject payload = JsonObject.of("x", 1);
        PatchOperation direct = new PatchOperation(name, JsonPointer.parse(""), payload, from);
        assertSame(payload, direct.getValue());
        assertEquals(from, direct.getFrom());
        PatchOperation copied = Sjf4j.global().deepCopy(direct);
        assertEquals(from, copied.getFrom());
        assertNotSame(payload, copied.getValue());

        JsonPatch parsed = JsonPatch.fromJson("[{\"op\":\"" + name
                + "\",\"path\":\"\",\"from\":\"/source\",\"value\":1}]");
        PatchOperation operation = (PatchOperation) parsed.getNode(0);
        assertEquals(from, operation.getFrom());
        assertEquals(1, operation.getValue());
        assertEquals(1, parsed.copyApply(null));
    }


    @Test
    void customHandlerValidatesBeforeExecutionInAllEntryPoints() {
        String name = "validation-custom-hook";
        int[] executions = {0};
        OperationRegistry.OperationHandler handler = new OperationRegistry.OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                if (!(operation.getValue() instanceof Number)) {
                    throw new PatchException("numeric value required");
                }
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                executions[0]++;
                return operation.getValue();
            }
        };
        OperationRegistry.register(name, handler);
        assertSame(handler, OperationRegistry.get(name));
        String invalid = "[{\"op\":\"" + name + "\",\"path\":\"\",\"value\":\"bad\"}]";
        assertThrows(PatchException.class, () -> JsonPatch.fromJson(invalid));
        JsonPatch bound = Sjf4j.global().fromJson(invalid, JsonPatch.class);
        assertThrows(PatchException.class, bound::validate);
        assertThrows(PatchException.class, () -> bound.apply((Object) null));
        assertThrows(PatchException.class, () -> bound.copyApply(null));
        assertEquals(0, executions[0]);

        JsonPatch valid = JsonPatch.fromJson("[{\"op\":\"" + name + "\",\"path\":\"\",\"value\":7}]");
        valid.validate();
        assertEquals(0, executions[0]);
        assertEquals(7, valid.apply((Object) null));
        assertEquals(7, valid.copyApply(null));
        assertEquals(2, executions[0]);
    }

    @Test
    void rejectsDuplicateRegistrationWithoutReplacingHandlers() {
        OperationRegistry.OperationHandler replacement = (target, operation) -> 99;
        for (String name : new String[]{"add", "remove", "replace", "copy", "move", "test", "exist", "ensurePut"}) {
            OperationRegistry.OperationHandler original = OperationRegistry.get(name);
            assertNotNull(original);
            assertThrows(IllegalArgumentException.class, () -> OperationRegistry.register(name, replacement));
            assertSame(original, OperationRegistry.get(name));
        }

        String name = "validation-duplicate-registration";
        OperationRegistry.OperationHandler original = (target, operation) -> 7;
        OperationRegistry.register(name, original);
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.register(name, replacement));
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.register(name, original));
        assertSame(original, OperationRegistry.get(name));
        assertEquals(7, new PatchOperation(name, JsonPointer.parse(""), null, null).apply(null));
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.register("", replacement));

        assertThrows(PatchException.class, () -> JsonPatch.fromJson(
                "[{\"op\":\"add\",\"path\":\"\"}]"));
        assertThrows(PatchException.class, () -> JsonPatch.fromJson(
                "[{\"op\":\"move\",\"path\":\"/a/b\",\"from\":\"/a\"}]"));
    }

    @Test
    void customValidationFailurePreservesUnexpectedCause() {
        String name = "validation-custom-hook-failure";
        IllegalStateException failure = new IllegalStateException("invalid configuration");
        OperationRegistry.register(name, new OperationRegistry.OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                throw failure;
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                throw new AssertionError("must not apply");
            }
        });
        PatchOperation operation = new PatchOperation(name, JsonPointer.parse(""), null, null);
        assertSame(failure, assertThrows(PatchException.class, operation::validate).getCause());
        assertSame(failure, assertThrows(PatchException.class, () -> operation.apply(null)).getCause());
    }

}
