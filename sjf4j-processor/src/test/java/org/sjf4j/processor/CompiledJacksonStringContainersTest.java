package org.sjf4j.processor;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sjf4j.exception.BindingException;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledJacksonStringContainersTest {
    @ParameterizedTest
    @ValueSource(strings = {"JACKSON2", "JACKSON3"})
    void stringContainersUseTypedCursorAndPreserveNullAndInvalidInput(String backend) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                    package fixture;
                    import java.util.*;
                    import org.sjf4j.annotation.binding.*;
                    @CompiledBinder(backend=Backend.%s) public interface Binder {
                        @Read List<String> list(String json);
                        @Read String[] array(byte[] json);
                        @Read Set<String> set(String json);
                    }
                    """.formatted(backend)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(source.contains(backend.equals("JACKSON2") ? "parser.nextTextValue()" : "parser.nextStringValue()"), source);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            String json = "[\"a\",null,\"\",\"a\",\"\\u4e2d\"]";
            List<String> expected = Arrays.asList("a", null, "", "a", "中");
            assertEquals(expected, type.getMethod("list", String.class).invoke(binder, json));
            assertArrayEquals(expected.toArray(new String[0]), (String[]) type.getMethod("array", byte[].class)
                    .invoke(binder, json.getBytes(StandardCharsets.UTF_8)));
            assertEquals(new LinkedHashSet<>(expected), type.getMethod("set", String.class).invoke(binder, json));
            assertEquals(List.of(), type.getMethod("list", String.class).invoke(binder, "[]"));
            assertNull(type.getMethod("list", String.class).invoke(binder, "null"));
            for (String invalid : List.of("[1]", "[true]", "[{}]", "[[]]", "[\"x\"", "[null", "[\"x\"] []")) {
                InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                        () -> type.getMethod("list", String.class).invoke(binder, invalid));
                assertInstanceOf(BindingException.class, failure.getCause(), invalid);
            }
        }
    }
}
