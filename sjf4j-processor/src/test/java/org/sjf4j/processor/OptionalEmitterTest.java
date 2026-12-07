package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;

import java.net.URLClassLoader;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class OptionalEmitterTest {

    @Test
    void generatedExpressionsCompileAndPreserveOneLayer() throws Exception {
        CompiledNodeKind generic = CompiledNodeKind.OPTIONAL;
        assertEquals("value.orElse(null)", OptionalEmitter.unwrap(generic, "value", true));
        assertEquals("value.isPresent()", OptionalEmitter.isPresent(generic, "value", true));
        assertEquals("java.util.Optional.of(value)", OptionalEmitter.wrap(generic, "value", true));
        String source = "package fixture; import java.util.*; public class Expressions {"
                + method(generic, "Optional<String>", "String", "String", "text")
                + method(CompiledNodeKind.OPTIONAL_INT, "OptionalInt", "Integer", "int", "number")
                + method(CompiledNodeKind.OPTIONAL_LONG, "OptionalLong", "Long", "long", "wide")
                + method(CompiledNodeKind.OPTIONAL_DOUBLE, "OptionalDouble", "Double", "double", "decimal")
                + "public static Optional<String> nested(Optional<Optional<String>> value) { return "
                + OptionalEmitter.unwrap(generic, "value", false) + "; }"
                + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Expressions.java", source), TestNavigatorProcessor.class, "-proc:none");
        assertTrue(result.success, result.diagnostics());

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> generated = Class.forName("fixture.Expressions", true, loader);
            check(generated, "text", Optional.class, String.class, String.class,
                    Optional.of("x"), Optional.empty(), "x");
            check(generated, "number", OptionalInt.class, Integer.class, int.class,
                    OptionalInt.of(3), OptionalInt.empty(), 3);
            check(generated, "wide", OptionalLong.class, Long.class, long.class,
                    OptionalLong.of(4L), OptionalLong.empty(), 4L);
            check(generated, "decimal", OptionalDouble.class, Double.class, double.class,
                    OptionalDouble.of(1.5), OptionalDouble.empty(), 1.5);
            assertEquals(Optional.empty(), generated.getMethod("nested", Optional.class)
                    .invoke(null, Optional.of(Optional.empty())));
        }
    }

    @Test
    void rejectsOtherKinds() {
        CompiledNodeKind kind = CompiledNodeKind.OBJECT_POJO;
        assertThrows(IllegalArgumentException.class, () -> OptionalEmitter.isPresent(kind, "value", false));
        assertThrows(IllegalArgumentException.class, () -> OptionalEmitter.get(kind, "value"));
        assertThrows(IllegalArgumentException.class, () -> OptionalEmitter.unwrap(kind, "value", false));
        assertThrows(IllegalArgumentException.class, () -> OptionalEmitter.wrap(kind, "value", false));
        assertThrows(IllegalArgumentException.class, () -> OptionalEmitter.empty(kind));
    }

    private static String method(CompiledNodeKind kind, String wrapper, String boxed,
                                 String content, String name) {
        return "public static " + boxed + " read" + name + "(" + wrapper + " value) { return "
                + OptionalEmitter.unwrap(kind, "value", false) + "; }"
                + "public static " + boxed + " readPresent" + name + "(" + wrapper + " value) { return "
                + OptionalEmitter.unwrap(kind, "value", true) + "; }"
                + "public static boolean present" + name + "(" + wrapper + " value) { return "
                + OptionalEmitter.isPresent(kind, "value", false) + "; }"
                + "public static " + content + " get" + name + "(" + wrapper + " value) { return "
                + OptionalEmitter.get(kind, "value") + "; }"
                + "public static " + wrapper + " wrap" + name + "(" + boxed + " value) { return "
                + OptionalEmitter.wrap(kind, "value", false) + "; }"
                + "public static " + wrapper + " wrapPresent" + name + "(" + content + " value) { return "
                + OptionalEmitter.wrap(kind, "value", true) + "; }"
                + "public static " + wrapper + " empty" + name + "() { return "
                + OptionalEmitter.empty(kind) + "; }";
    }

    private static void check(Class<?> generated, String name, Class<?> wrapper,
                              Class<?> boxed, Class<?> content, Object present, Object empty, Object value)
            throws Exception {
        assertNull(generated.getMethod("read" + name, wrapper).invoke(null, (Object) null));
        assertNull(generated.getMethod("read" + name, wrapper).invoke(null, empty));
        assertEquals(value, generated.getMethod("read" + name, wrapper).invoke(null, present));
        assertNull(generated.getMethod("readPresent" + name, wrapper).invoke(null, empty));
        assertEquals(value, generated.getMethod("readPresent" + name, wrapper).invoke(null, present));
        assertEquals(false, generated.getMethod("present" + name, wrapper).invoke(null, (Object) null));
        assertEquals(false, generated.getMethod("present" + name, wrapper).invoke(null, empty));
        assertEquals(true, generated.getMethod("present" + name, wrapper).invoke(null, present));
        assertEquals(content, generated.getMethod("get" + name, wrapper).getReturnType());
        assertEquals(value, generated.getMethod("get" + name, wrapper).invoke(null, present));
        assertEquals(empty, generated.getMethod("wrap" + name, boxed).invoke(null, (Object) null));
        assertEquals(present, generated.getMethod("wrap" + name, boxed).invoke(null, value));
        assertEquals(present, generated.getMethod("wrapPresent" + name, content).invoke(null, value));
        assertEquals(empty, generated.getMethod("empty" + name).invoke(null));
    }
}
