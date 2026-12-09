package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class CompiledBinderOptionalReadTest {

    @Test
    void readsOptionalContentWithoutMaterializingTypedTrees() throws Exception {
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE", "SNAKE"}) {
            String options = "backend=Backend." + backend + ("SNAKE".equals(backend) ? ",format=Format.YAML" : "");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", """
                    package fixture;
                    import java.util.*;
                    import java.io.*;
                    import org.sjf4j.annotation.binding.*;
                    @CompiledBinder(%s,exactNumbers=true) public interface Binder {
                        @Read Optional<Bean> bean(String input);
                        @Read Optional<Bean> bean(byte[] input);
                        @Read Optional<Bean> bean(InputStream input);
                        @Read Optional<Optional<Integer>> nested(String input);
                        @Read OptionalInt number(String input);
                        @Read OptionalLong total(String input);
                        @Read OptionalDouble ratio(String input);
                        @Read List<Optional<Child>> children(String input);
                        @Read Map<String,OptionalInt> numbers(String input);
                        @Read Optional<Child>[] array(String input);
                        @Read Optional<Child> child(byte[] input);
                        @Read Optional raw(String input);
                        @Read Optional<Number> exact(String input);
                        @Read Creator creator(String input);
                        @Read Set<OptionalInt> set(String input);
                        @Read Optional<OptionalInt> nestedPrimitive(String input);
                        @Read Optional<Child> child(Reader input);
                        @Read Optional<Child> child(String input);
                        class Child { public int id; }
                        class Bean {
                            public Optional<Child> child;
                            public OptionalInt number = OptionalInt.of(9);
                            public OptionalLong missing = OptionalLong.of(5);
                            public Optional<List<Optional<Child>>> items;
                            public int tail;
                        }
                        record Creator(Optional<Child> child, OptionalDouble number) {}
                    }
                    """.formatted(options)), CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String source = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(source.contains("Optional.ofNullable("), source);
            assertTrue(source.contains("OptionalInt.of("), source);
            if ("JACKSON3".equals(backend)) {
                assertTrue(source.contains(".nativeParser())"), source);
                assertTrue(source.contains("getIntValue()"), source);
            }
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Binder_Impl");
                Class<?> beanType = loader.loadClass("fixture.Binder$Bean");
                Class<?> childType = loader.loadClass("fixture.Binder$Child");
                Object binder = impl.getConstructor().newInstance();
                String json = "{\"child\":{\"id\":3},\"number\":null,\"items\":[null,{\"id\":4}],\"tail\":8}";
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                for (Object bean : List.of(
                        ((Optional<?>) impl.getMethod("bean", String.class).invoke(binder, json)).orElseThrow(),
                        ((Optional<?>) impl.getMethod("bean", byte[].class).invoke(binder, bytes)).orElseThrow(),
                        ((Optional<?>) impl.getMethod("bean", java.io.InputStream.class)
                                .invoke(binder, new ByteArrayInputStream(bytes))).orElseThrow())) {
                    assertEquals(3, childType.getField("id").get(((Optional<?>) beanType.getField("child").get(bean)).orElseThrow()));
                    assertEquals(OptionalInt.empty(), beanType.getField("number").get(bean));
                    assertEquals(OptionalLong.of(5), beanType.getField("missing").get(bean));
                    List<?> items = (List<?>) ((Optional<?>) beanType.getField("items").get(bean)).orElseThrow();
                    assertEquals(Optional.empty(), items.get(0));
                    assertEquals(4, childType.getField("id").get(((Optional<?>) items.get(1)).orElseThrow()));
                    assertEquals(8, beanType.getField("tail").get(bean));
                }
                assertEquals(Optional.empty(), impl.getMethod("bean", String.class).invoke(binder, "null"));
                assertEquals(Optional.empty(), impl.getMethod("nested", String.class).invoke(binder, "null"));
                assertEquals(Optional.of("raw"), impl.getMethod("raw", String.class).invoke(binder, "\"raw\""));
                assertEquals(Optional.of(new java.math.BigDecimal("0.123456789123456789")),
                        impl.getMethod("exact", String.class).invoke(binder, "0.123456789123456789"), backend);
                assertEquals(Optional.of(Optional.of(7)), impl.getMethod("nested", String.class).invoke(binder, "7"));
                assertEquals(OptionalInt.of(0), impl.getMethod("number", String.class).invoke(binder, "0"));
                assertEquals(OptionalInt.empty(), impl.getMethod("number", String.class).invoke(binder, "null"));
                assertEquals(java.util.Set.of(OptionalInt.empty(), OptionalInt.of(1)),
                        impl.getMethod("set", String.class).invoke(binder, "[null,1,null]"));
                assertEquals(Optional.empty(), impl.getMethod("nestedPrimitive", String.class).invoke(binder, "null"));
                assertEquals(Optional.of(OptionalInt.of(1)), impl.getMethod("nestedPrimitive", String.class).invoke(binder, "1"));
                assertEquals(Optional.empty(), impl.getMethod("child", byte[].class)
                        .invoke(binder, "null".getBytes(StandardCharsets.UTF_8)));
                Object readerChild = ((Optional<?>) impl.getMethod("child", java.io.Reader.class)
                        .invoke(binder, new java.io.StringReader("{\"id\":11}"))).orElseThrow();
                assertEquals(11, childType.getField("id").get(readerChild));
                assertEquals(OptionalLong.of(2147483648L), impl.getMethod("total", String.class).invoke(binder, "2147483648"));
                assertEquals(OptionalDouble.of(1.25), impl.getMethod("ratio", String.class).invoke(binder, "1.25"));
                assertEquals(Map.of("a", OptionalInt.empty(), "b", OptionalInt.of(2)),
                        impl.getMethod("numbers", String.class).invoke(binder, "{\"a\":null,\"b\":2}"));
                List<?> children = (List<?>) impl.getMethod("children", String.class).invoke(binder, "[null,{\"id\":6},null]");
                assertEquals(Optional.empty(), children.get(0));
                assertEquals(6, childType.getField("id").get(((Optional<?>) children.get(1)).orElseThrow()));
                assertEquals(Optional.empty(), children.get(2));
                Object[] array = (Object[]) impl.getMethod("array", String.class).invoke(binder, "[null,{\"id\":7}]");
                assertEquals(Optional.empty(), array[0]);
                assertEquals(7, childType.getField("id").get(((Optional<?>) array[1]).orElseThrow()));
                Object child = ((Optional<?>) impl.getMethod("child", byte[].class)
                        .invoke(binder, "{\"id\":9}".getBytes(StandardCharsets.UTF_8))).orElseThrow();
                assertEquals(9, childType.getField("id").get(child));
                Object creator = impl.getMethod("creator", String.class).invoke(binder, "{\"child\":null,\"number\":null}");
                assertEquals(Optional.empty(), creator.getClass().getMethod("child").invoke(creator));
                assertEquals(OptionalDouble.empty(), creator.getClass().getMethod("number").invoke(creator));
                Object missing = impl.getMethod("creator", String.class).invoke(binder, "{}");
                assertNull(missing.getClass().getMethod("child").invoke(missing));
            }
        }
    }

    @Test
    void rejectsUnsupportedDirectComposition() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.binding.*;
                @CompiledBinder(backend=Backend.SIMPLE) public interface Binder {
                    @Read Optional<UUID> read(String input);
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Direct Optional composition with OneOf, ValueCodec or ExternalNode"),
                result.diagnostics());
    }

    @Test
    void rejectsKnownExternalAndOneOfOptionalContentInBothDirections() throws Exception {
        for (String type : List.of("com.fasterxml.jackson.databind.JsonNode", "Choice")) {
            for (String method : List.of("@Read Optional<%s> read(String input);",
                    "@Write String write(Optional<%s> value);")) {
                NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                        "fixture/Binder.java", """
                        package fixture;
                        import java.util.*;
                        import org.sjf4j.annotation.binding.*;
                        import org.sjf4j.annotation.node.*;
                        @CompiledBinder(backend=Backend.JACKSON2) public interface Binder {
                            %s
                            @OneOf(cases=@OneOfCase(type=Bean.class))
                            interface Choice {}
                            class Bean implements Choice { public int id; }
                        }
                        """.formatted(method.formatted(type))), CodegenProcessor.class);
                assertFalse(result.success, result.diagnostics());
                assertTrue(result.diagnostics().contains("Direct Optional composition with OneOf, ValueCodec or ExternalNode"),
                        result.diagnostics());
            }
        }
    }
}
