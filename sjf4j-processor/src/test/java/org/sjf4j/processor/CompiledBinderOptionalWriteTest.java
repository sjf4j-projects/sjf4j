package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class CompiledBinderOptionalWriteTest {

    @Test
    void writesTransparentOptionalValuesAcrossBackendsAndOutputModes() throws Exception {
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE", "SNAKE"}) {
            String options = "backend=Backend." + backend + ("SNAKE".equals(backend) ? ",format=Format.YAML" : "");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", """
                    package fixture;
                    import java.util.*;
                    import java.io.*;
                    import org.sjf4j.annotation.binding.*;
                    @CompiledBinder(%s) public interface Binder {
                        @Write String write(Model value);
                        @Write byte[] bytes(Model value);
                        @Write void stream(Model value, OutputStream output);
                        @Write void writer(Model value, Writer output);
                        @Write String text(Optional<String> value);
                        @Write String raw(Optional value);
                        @Write String integer(OptionalInt value);
                        @Write String total(OptionalLong value);
                        @Write String ratio(OptionalDouble value);
                        @Write String nested(Optional<Optional<Integer>> value);
                        @Write String numbers(List<OptionalInt> value);
                        @Write String array(OptionalLong[] value);
                        @Write String set(Set<Optional<String>> value);
                        @Read Object parse(String input);
                        @Read Map<String,Object> parseObject(String input);
                        class Child { public int id = 9; }
                        class Model {
                            public Optional<Child> child = Optional.of(new Child());
                            public OptionalInt count = OptionalInt.of(0);
                            public OptionalLong missing = OptionalLong.empty();
                            public OptionalDouble ratio = OptionalDouble.of(1.25);
                            public Optional<String> absent = null;
                            public Optional<Optional<Integer>> nested = Optional.of(Optional.empty());
                            public Optional<Object> dynamic = Optional.of(OptionalInt.empty());
                            public Optional<List<Optional<Child>>> items =
                                    Optional.of(Arrays.asList(Optional.empty(), Optional.of(new Child()), null));
                            public Map<String,Optional<OptionalInt>> entries = new LinkedHashMap<>();
                            public int tail = 8;
                            private int calls;
                            public Optional<String> getLabel() { calls++; return Optional.of("hello"); }
                            public int calls() { return calls; }
                            public Model() {
                                entries.put("a", Optional.of(OptionalInt.empty()));
                                entries.put("b", Optional.of(OptionalInt.of(7)));
                                entries.put("c", null);
                            }
                        }
                    }
                    """.formatted(options),
                    "fixture/Omit.java", """
                    package fixture;
                    import org.sjf4j.annotation.binding.*;
                    @CompiledBinder(%s,includeNulls=false) public interface Omit extends Binder {}
                    """.formatted(options)), CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String source = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(source.contains(".getAsInt()"), source);
            assertTrue(source.contains(".getAsLong()"), source);
            assertTrue(source.contains(".getAsDouble()"), source);
            assertTrue(source.contains(".isPresent()"), source);
            if ("FASTJSON2".equals(backend)) {
                assertTrue(source.contains("writeInt32("), source);
                assertTrue(source.contains("Utf8("), source);
                assertTrue(source.contains("Utf16("), source);
            }
            if (!"SIMPLE".equals(backend) && !"SNAKE".equals(backend)) {
                String omit = result.generatedSource("fixture/Omit_Impl.java");
                assertTrue(omit.contains(".isPresent()"), omit);
            }
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Binder_Impl");
                Class<?> omitImpl = loader.loadClass("fixture.Omit_Impl");
                Class<?> modelType = loader.loadClass("fixture.Binder$Model");
                Object binder = impl.getConstructor().newInstance();
                Object omit = omitImpl.getConstructor().newInstance();
                Object model = modelType.getConstructor().newInstance();
                java.lang.reflect.Method parse = impl.getMethod("parse", String.class);
                java.lang.reflect.Method parseObject = impl.getMethod("parseObject", String.class);

                for (Object target : List.of(binder, omit)) {
                    boolean include = target == binder;
                    Class<?> writerType = target.getClass();
                    Map<?,?> full = (Map<?,?>) parseObject.invoke(binder,
                            writerType.getMethod("write", modelType).invoke(target, model));
                    assertEquals(9, ((Number) ((Map<?,?>) full.get("child")).get("id")).intValue(), backend);
                    assertEquals(0, ((Number) full.get("count")).intValue(), backend);
                    assertEquals(1.25, ((Number) full.get("ratio")).doubleValue(), backend);
                    assertEquals(8, ((Number) full.get("tail")).intValue(), backend);
                    assertEquals("hello", full.get("label"), backend);
                    for (String key : List.of("missing", "absent", "nested", "dynamic")) {
                        assertEquals(include, full.containsKey(key), backend + ": " + key);
                        assertNull(full.get(key), backend + ": " + key);
                    }
                    List<?> items = (List<?>) full.get("items");
                    assertEquals(3, items.size(), backend);
                    assertNull(items.get(0), backend);
                    assertEquals(9, ((Number) ((Map<?,?>) items.get(1)).get("id")).intValue(), backend);
                    assertNull(items.get(2), backend);
                    Map<?,?> entries = (Map<?,?>) full.get("entries");
                    assertEquals(include, entries.containsKey("a"), backend);
                    assertEquals(include, entries.containsKey("c"), backend);
                    assertNull(entries.get("a"), backend);
                    assertNull(entries.get("c"), backend);
                    assertEquals(7, ((Number) entries.get("b")).intValue(), backend);

                    byte[] bytes = (byte[]) writerType.getMethod("bytes", modelType).invoke(target, model);
                    assertEquals(full, parseObject.invoke(binder, new String(bytes, StandardCharsets.UTF_8)), backend);
                    ByteArrayOutputStream stream = new ByteArrayOutputStream();
                    writerType.getMethod("stream", modelType, java.io.OutputStream.class).invoke(target, model, stream);
                    assertEquals(full, parseObject.invoke(binder, stream.toString(StandardCharsets.UTF_8)), backend);
                    StringWriter writer = new StringWriter();
                    writerType.getMethod("writer", modelType, java.io.Writer.class).invoke(target, model, writer);
                    assertEquals(full, parseObject.invoke(binder, writer.toString()), backend);

                    assertNull(parse.invoke(binder, writerType.getMethod("text", Optional.class)
                            .invoke(target, Optional.empty())), backend);
                    assertNull(parse.invoke(binder, writerType.getMethod("text", Optional.class)
                            .invoke(target, new Object[]{null})), backend);
                    assertEquals("hello", parse.invoke(binder, writerType.getMethod("text", Optional.class)
                            .invoke(target, Optional.of("hello"))), backend);
                    assertNull(parse.invoke(binder, writerType.getMethod("raw", Optional.class)
                            .invoke(target, Optional.of(OptionalInt.empty()))), backend);
                    assertEquals(0, ((Number) parse.invoke(binder, writerType.getMethod("integer", OptionalInt.class)
                            .invoke(target, OptionalInt.of(0)))).intValue(), backend);
                    assertNull(parse.invoke(binder, writerType.getMethod("integer", OptionalInt.class)
                            .invoke(target, OptionalInt.empty())), backend);
                    assertEquals(2147483648L, ((Number) parse.invoke(binder, writerType.getMethod("total", OptionalLong.class)
                            .invoke(target, OptionalLong.of(2147483648L)))).longValue(), backend);
                    assertEquals(1.25, ((Number) parse.invoke(binder, writerType.getMethod("ratio", OptionalDouble.class)
                            .invoke(target, OptionalDouble.of(1.25)))).doubleValue(), backend);
                    assertNull(parse.invoke(binder, writerType.getMethod("nested", Optional.class)
                            .invoke(target, Optional.of(Optional.empty()))), backend);
                    List<?> numbers = (List<?>) parse.invoke(binder, writerType.getMethod("numbers", List.class)
                            .invoke(target, Arrays.asList(OptionalInt.of(3), OptionalInt.empty(), null)));
                    assertEquals(3, numbers.size(), backend);
                    assertEquals(3, ((Number) numbers.get(0)).intValue(), backend);
                    assertNull(numbers.get(1), backend);
                    assertNull(numbers.get(2), backend);
                    List<?> array = (List<?>) parse.invoke(binder, writerType.getMethod("array", OptionalLong[].class)
                            .invoke(target, (Object) new OptionalLong[]{OptionalLong.empty(), OptionalLong.of(5), null}));
                    assertEquals(3, array.size(), backend);
                    assertNull(array.get(0), backend);
                    assertEquals(5, ((Number) array.get(1)).intValue(), backend);
                    assertNull(array.get(2), backend);
                    java.util.Set<Optional<String>> set = new java.util.LinkedHashSet<>(Arrays.asList(Optional.empty(), Optional.of("x"), null));
                    assertEquals(Arrays.asList(null, "x", null), parse.invoke(binder, writerType.getMethod("set", java.util.Set.class)
                            .invoke(target, set)), backend);
                }
                assertEquals(8, modelType.getMethod("calls").invoke(model), backend);
            }
        }
    }

    @Test
    void rejectsDirectOptionalCodecWrite() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.binding.*;
                @CompiledBinder(backend=Backend.SIMPLE) public interface Binder {
                    @Write String write(Optional<UUID> value);
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Direct Optional composition with OneOf, ValueCodec or ExternalNode"),
                result.diagnostics());
    }
}
