package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.NodeException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionRegistryBuiltinTest {

    private static final Object[] NO_ARGS = new Object[0];

    @Test
    void testBuiltinsAndLookup() {
        assertTrue(FunctionRegistry.exists("length"));
        assertNotNull(FunctionRegistry.get("sum"));
        assertTrue(FunctionRegistry.getFunctionNames().contains("avg"));
        assertNull(FunctionRegistry.get("missing"));

        assertEquals(3, FunctionRegistry.invoke("length", "abc", null, NO_ARGS));
        assertEquals(2, FunctionRegistry.invoke("length", JsonObject.of("a", 1, "b", 2), null, NO_ARGS));
        assertEquals(3, FunctionRegistry.invoke("length", JsonArray.of(1, 2, 3), null, NO_ARGS));
        assertEquals(3, FunctionRegistry.invoke("count", JsonArray.of(1, 2, 3), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("length", true, null, NO_ARGS));
        assertEquals("x", FunctionRegistry.invoke("value", "x", null, NO_ARGS));
        assertEquals(6.0d, (Double) FunctionRegistry.invoke("sum", JsonArray.of(1, 2, 3), null, NO_ARGS));
        assertEquals(0.0d, (Double) FunctionRegistry.invoke("sum", JsonObject.of("a", 1), null, NO_ARGS));
        assertEquals(1.0d, (Double) FunctionRegistry.invoke("min", JsonArray.of(3, 1, 2), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("min", JsonArray.of(), null, NO_ARGS));
        assertEquals(3.0d, (Double) FunctionRegistry.invoke("max", JsonArray.of(3, 1, 2), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("max", JsonArray.of(), null, NO_ARGS));
        assertEquals(2.0d, (Double) FunctionRegistry.invoke("avg", JsonArray.of(1, 2, 3), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("avg", JsonArray.of(), null, NO_ARGS));
        assertEquals(Math.sqrt(2.0d / 3.0d), (Double) FunctionRegistry.invoke("stddev", JsonArray.of(1, 2, 3), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("stddev", JsonArray.of(), null, NO_ARGS));
        assertEquals("a", FunctionRegistry.invoke("first", JsonArray.of("a", "b"), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("first", JsonArray.of(), null, NO_ARGS));
        assertEquals("b", FunctionRegistry.invoke("last", JsonArray.of("a", "b"), null, NO_ARGS));
        assertNull(FunctionRegistry.invoke("last", JsonArray.of(), null, NO_ARGS));
        assertTrue((Boolean) FunctionRegistry.invoke("match", "alice@example.com", null, new Object[]{"alice@example.com"}));
        assertFalse((Boolean) FunctionRegistry.invoke("match", 123, null, new Object[]{"alice@example.com"}));
        assertTrue((Boolean) FunctionRegistry.invoke("search", "alice@example.com", null, new Object[]{"example"}));
        assertFalse((Boolean) FunctionRegistry.invoke("search", 123, null, new Object[]{"example"}));
        assertNull(FunctionRegistry.invoke("count", JsonObject.of("a", 1), null, NO_ARGS));
    }

    @Test
    void registeredNamesCannotBeReplacedOrRemoved() {
        for (String name : FunctionRegistry.getFunctionNames()) {
            FunctionRegistry.FunctionDescriptor original = FunctionRegistry.get(name);
            assertThrows(NodeException.class, () -> FunctionRegistry.register(
                    new FunctionRegistry.FunctionDescriptor(name, (target, args) -> null)));
            assertTrue(original == FunctionRegistry.get(name));
        }
        assertThrows(UnsupportedOperationException.class,
                () -> FunctionRegistry.getFunctionNames().remove("match"));
        assertThrows(UnsupportedOperationException.class,
                () -> FunctionRegistry.getFunctionNames().clear());
    }

    @Test
    void testBuiltinErrorsAndCustomRegistration() {
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("missing", null, null, NO_ARGS));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("length", "abc", null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("count", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("value", "x", null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("sum", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("min", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("max", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("avg", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("stddev", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("first", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("last", JsonArray.of(), null, new Object[]{1}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("match", "abc", null, NO_ARGS));
        assertEquals(false, FunctionRegistry.invoke("match", "abc", null, new Object[]{null}));
        assertEquals(false, FunctionRegistry.invoke("match", "abc", null, new Object[]{JsonObject.of("p", 1)}));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("search", "abc", null, NO_ARGS));
        assertEquals(false, FunctionRegistry.invoke("search", "abc", null, new Object[]{null}));
        assertEquals(false, FunctionRegistry.invoke("search", "abc", null, new Object[]{JsonObject.of("p", 1)}));
        assertThrows(NodeException.class, () -> new FunctionRegistry.FunctionDescriptor("", (target, args) -> null));
        assertThrows(NullPointerException.class, () -> new FunctionRegistry.FunctionDescriptor(null, (target, args) -> null));
        assertThrows(NullPointerException.class, () -> new FunctionRegistry.FunctionDescriptor("x", null));

        FunctionRegistry.FunctionDescriptor descriptor =
                new FunctionRegistry.FunctionDescriptor("triple", (target, args) -> ((Number) target).intValue() * 3);
        FunctionRegistry.register(descriptor);

        assertThrows(NodeException.class, () -> FunctionRegistry.register(descriptor));
        assertThrows(NodeException.class, () -> FunctionRegistry.register(
                new FunctionRegistry.FunctionDescriptor("triple", (target, args) -> -1)));
        assertEquals("triple", descriptor.getName());
        assertEquals(12, FunctionRegistry.invoke("triple", 4, null, NO_ARGS));
        FunctionRegistry.register(new FunctionRegistry.FunctionDescriptor("boom", (target, args) -> {
            throw new IllegalStateException("boom");
        }));
        assertThrows(NodeException.class, () -> FunctionRegistry.invoke("boom", 1, null, NO_ARGS));
    }
}
