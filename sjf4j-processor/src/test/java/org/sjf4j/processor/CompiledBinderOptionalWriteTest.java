package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;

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
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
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
                        @Write String dynamicMap(Map<String,Object> value);
                        @Write String jojo(Jojo value);
                        @Write String wildcard(Optional<? extends Child> value);
                        @Read Model readModel(String input);
                        @Read Creator readCreator(String input);
                        @Read Object parse(String input);
                        @Read Map<String,Object> parseObject(String input);
                        class Child { public int id = 9; }
                        record Creator(OptionalInt count, Optional<OptionalLong> nested, Optional<Child> child) {}
                        class Jojo extends org.sjf4j.JsonObject {
                            public Object declared = Optional.of(OptionalLong.empty());
                            public OptionalInt count = OptionalInt.of(0);
                            public Jojo() {
                                put("empty", Optional.of(OptionalDouble.empty()));
                                put("present", Optional.of("ok"));
                                put("nil", null);
                            }
                        }
                        class Model {
                            public Optional<Child> child = Optional.of(new Child());
                            public OptionalInt count = OptionalInt.of(0);
                            public OptionalLong missing = OptionalLong.empty();
                            public OptionalDouble ratio = OptionalDouble.of(1.25);
                            public Optional<String> absent = null;
                            public Optional<Optional<Integer>> nested = Optional.of(Optional.empty());
                            public Optional<Object> dynamic = Optional.of(OptionalInt.empty());
                            public Object dynamicEmpty = Optional.of(OptionalInt.empty());
                            public Object dynamicPresent = Optional.of(OptionalLong.of(4));
                            public Map<String,Object> dynamicEntries = new LinkedHashMap<>();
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
                                dynamicEntries.put("a", Optional.of(OptionalInt.empty()));
                                dynamicEntries.put("b", OptionalInt.of(6));
                                dynamicEntries.put("c", null);
                            }
                        }
                    }
                    """.formatted(options),
                    "fixture/Omit.java", """
                    package fixture;
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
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
                assertTrue(omit.contains("Optionals.isNullOrEmpty(dynamicValue)"), omit);
                assertTrue(omit.contains("Optionals.isNullOrEmpty(mapValue)"), omit);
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

                Binder<?, ?> runtimeReader = runtime(backend, NodeConfig.DEFAULT);
                java.lang.reflect.Method readModel = impl.getMethod("readModel", String.class);
                java.lang.reflect.Method readCreator = impl.getMethod("readCreator", String.class);
                Class<?> creatorType = loader.loadClass("fixture.Binder$Creator");
                checkReadParity(runtimeReader, binder, readModel, readCreator, modelType, creatorType, backend);

                for (Object target : List.of(binder, omit)) {
                    boolean include = target == binder;
                    Class<?> writerType = target.getClass();
                    String document = (String) writerType.getMethod("write", modelType).invoke(target, model);
                    Map<?,?> full = (Map<?,?>) parseObject.invoke(binder, document);
                    assertReadModelParity(runtimeReader.readNode(document, modelType),
                            readModel.invoke(binder, document), modelType, backend);
                    Binder<?, ?> runtime = runtime(backend, new NodeConfig(include));
                    assertEquals(runtime.readNode(runtime.writeNodeAsString(modelType.getConstructor().newInstance()), Map.class),
                            full, backend + ": Runtime POJO parity");
                    assertEquals(9, ((Number) ((Map<?,?>) full.get("child")).get("id")).intValue(), backend);
                    assertEquals(0, ((Number) full.get("count")).intValue(), backend);
                    assertEquals(1.25, ((Number) full.get("ratio")).doubleValue(), backend);
                    assertEquals(8, ((Number) full.get("tail")).intValue(), backend);
                    assertEquals("hello", full.get("label"), backend);
                    for (String key : List.of("missing", "absent", "nested", "dynamic", "dynamicEmpty")) {
                        assertEquals(include, full.containsKey(key), backend + ": " + key);
                        assertNull(full.get(key), backend + ": " + key);
                    }
                    assertEquals(4, ((Number) full.get("dynamicPresent")).intValue(), backend);
                    Map<?,?> dynamicEntries = (Map<?,?>) full.get("dynamicEntries");
                    assertEquals(include, dynamicEntries.containsKey("a"), backend);
                    assertEquals(include, dynamicEntries.containsKey("c"), backend);
                    assertEquals(6, ((Number) dynamicEntries.get("b")).intValue(), backend);
                    assertNull(dynamicEntries.get("a"), backend);
                    assertNull(dynamicEntries.get("c"), backend);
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
                    Map<String,Object> dynamicMap = new java.util.LinkedHashMap<>();
                    dynamicMap.put("empty", Optional.of(OptionalInt.empty()));
                    dynamicMap.put("present", OptionalInt.of(0));
                    dynamicMap.put("null", null);
                    Map<?,?> dynamicRaw = (Map<?,?>) parseObject.invoke(binder, writerType.getMethod("dynamicMap", Map.class)
                            .invoke(target, dynamicMap));
                    assertEquals(runtime.readNode(runtime.writeNodeAsString(dynamicMap), Map.class), dynamicRaw, backend);
                    assertEquals(include, dynamicRaw.containsKey("empty"), backend);
                    assertEquals(include, dynamicRaw.containsKey("null"), backend);
                    assertEquals(0, ((Number) dynamicRaw.get("present")).intValue(), backend);
                    Class<?> jojoType = loader.loadClass("fixture.Binder$Jojo");
                    Object jojo = jojoType.getConstructor().newInstance();
                    Map<?,?> jojoRaw = (Map<?,?>) parseObject.invoke(binder, writerType.getMethod("jojo", jojoType).invoke(target, jojo));
                    assertEquals(runtime.readNode(runtime.writeNodeAsString(jojo), Map.class), jojoRaw, backend);
                    for (String key : List.of("declared", "empty", "nil")) {
                        assertEquals(include, jojoRaw.containsKey(key), backend + ": " + key);
                        assertNull(jojoRaw.get(key), backend);
                    }
                    assertEquals("ok", jojoRaw.get("present"), backend);
                    assertEquals(0, ((Number) jojoRaw.get("count")).intValue(), backend);
                    Class<?> childType = loader.loadClass("fixture.Binder$Child");
                    Map<?,?> wildcard = (Map<?,?>) parseObject.invoke(binder, writerType.getMethod("wildcard", Optional.class)
                            .invoke(target, Optional.of(childType.getConstructor().newInstance())));
                    assertEquals(9, ((Number) wildcard.get("id")).intValue(), backend);
                }
                assertEquals(8, modelType.getMethod("calls").invoke(model), backend);
            }
        }
    }

    private static void checkReadParity(Binder<?, ?> runtime, Object binder,
                                        java.lang.reflect.Method readModel, java.lang.reflect.Method readCreator,
                                        Class<?> modelType, Class<?> creatorType, String backend) throws Exception {
        String input = "{\"count\":null,\"ratio\":0,\"nested\":null,\"dynamic\":null,"
                + "\"items\":[null,{\"id\":2}],\"entries\":{\"a\":null,\"b\":0},\"tail\":13}";
        for (String document : List.of("{}", input)) {
            Object expected = runtime.readNode(document, modelType);
            Object actual = readModel.invoke(binder, document);
            assertReadModelParity(expected, actual, modelType, backend);
        }
        Object absent = readModel.invoke(binder, "{}");
        assertEquals(OptionalInt.of(0), modelType.getField("count").get(absent), backend);
        assertEquals(Optional.of(Optional.empty()), modelType.getField("nested").get(absent), backend);
        assertNull(modelType.getField("absent").get(absent), backend);
        Object explicit = readModel.invoke(binder, input);
        assertEquals(OptionalInt.empty(), modelType.getField("count").get(explicit), backend);
        assertEquals(OptionalDouble.of(0), modelType.getField("ratio").get(explicit), backend);
        assertEquals(Optional.empty(), modelType.getField("nested").get(explicit), backend);
        assertEquals(Optional.empty(), modelType.getField("dynamic").get(explicit), backend);
        assertEquals(Map.of("a", Optional.empty(), "b", Optional.of(OptionalInt.of(0))),
                modelType.getField("entries").get(explicit), backend);
        assertEquals(13, modelType.getField("tail").get(explicit), backend);

        for (String document : List.of("{}", "{\"count\":null,\"nested\":null,\"child\":null}",
                "{\"count\":0,\"nested\":2147483648,\"child\":{\"id\":4}}")) {
            Object expected = runtime.readNode(document, creatorType);
            Object actual = readCreator.invoke(binder, document);
            for (String property : List.of("count", "nested")) {
                java.lang.reflect.Method getter = creatorType.getMethod(property);
                assertEquals(getter.invoke(expected), getter.invoke(actual), backend + ": Creator " + property);
            }
            assertOptionalChildEquals(creatorType.getMethod("child").invoke(expected),
                    creatorType.getMethod("child").invoke(actual), backend);
        }
        Object missing = readCreator.invoke(binder, "{}");
        Object nil = readCreator.invoke(binder, "{\"count\":null,\"nested\":null,\"child\":null}");
        assertNull(creatorType.getMethod("count").invoke(missing), backend);
        assertNull(creatorType.getMethod("nested").invoke(missing), backend);
        assertNull(creatorType.getMethod("child").invoke(missing), backend);
        assertEquals(OptionalInt.empty(), creatorType.getMethod("count").invoke(nil), backend);
        assertEquals(Optional.empty(), creatorType.getMethod("nested").invoke(nil), backend);
        assertEquals(Optional.empty(), creatorType.getMethod("child").invoke(nil), backend);
    }

    private static void assertReadModelParity(Object expected, Object actual,
                                              Class<?> modelType, String backend) throws Exception {
        for (String property : List.of("count", "missing", "ratio", "absent", "nested", "dynamic",
                "dynamicEmpty", "dynamicPresent", "dynamicEntries", "entries", "tail")) {
            java.lang.reflect.Field field = modelType.getField(property);
            assertEquals(field.get(expected), field.get(actual), backend + ": " + property);
        }
        assertOptionalChildEquals(modelType.getField("child").get(expected),
                modelType.getField("child").get(actual), backend);
        Optional<?> expectedItems = (Optional<?>) modelType.getField("items").get(expected);
        Optional<?> actualItems = (Optional<?>) modelType.getField("items").get(actual);
        assertEquals(expectedItems.isPresent(), actualItems.isPresent(), backend);
        if (expectedItems.isPresent()) {
            List<?> left = (List<?>) expectedItems.get();
            List<?> right = (List<?>) actualItems.get();
            assertEquals(left.size(), right.size(), backend);
            for (int i = 0; i < left.size(); i++) {
                assertOptionalChildEquals(left.get(i), right.get(i), backend);
            }
        }
    }

    private static void assertOptionalChildEquals(Object expected, Object actual, String backend) throws Exception {
        if (expected == null) {
            assertNull(actual, backend);
            return;
        }
        Optional<?> left = (Optional<?>) expected;
        Optional<?> right = assertInstanceOf(Optional.class, actual, backend);
        assertEquals(left.isPresent(), right.isPresent(), backend);
        if (left.isPresent()) {
            Object child = left.get();
            assertEquals(child.getClass().getField("id").get(child),
                    child.getClass().getField("id").get(right.get()), backend);
        }
    }

    private static Binder<?, ?> runtime(String backend, NodeConfig config) {
        switch (backend) {
            case "JACKSON2": return new Jackson2Binder(config);
            case "JACKSON3": return new Jackson3Binder(config);
            case "FASTJSON2": return new Fastjson2Binder(config);
            case "GSON": return new GsonBinder(config);
            case "JSONP": return new JsonpBinder(config);
            case "SIMPLE": return new SimpleJsonBinder(config);
            case "SNAKE": return new SnakeBinder(config);
            default: throw new AssertionError(backend);
        }
    }

    @Test
    void composesOptionalWithCodecAndTypeLevelOneOf() throws Exception {
        java.util.UUID uuid = java.util.UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        java.time.Instant instant = java.time.Instant.parse("2024-01-01T10:00:00Z");
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE", "SNAKE"}) {
            String options = "backend=Backend." + backend + ("SNAKE".equals(backend) ? ",format=Format.YAML" : "");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", """
                    package fixture;
                    import java.util.*;
                    import java.time.Instant;
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                    import org.sjf4j.annotation.node.*;
                    @CompiledBinder(%s) public interface Binder {
                        @Read Optional<UUID> uuid(String input);
                        @Write String uuid(Optional<UUID> value);
                        @Read Optional<Instant> instant(String input);
                        @Write String instant(Optional<Instant> value);
                        @Read Optional<Choice> choice(String input);
                        @Write String choice(Optional<Choice> value);
                        @Read Optional<Keyed> keyed(String input);
                        @Read Model read(String input);
                        @Write String write(Model value);
                        @Write byte[] bytes(Model value);
                        @Read Object raw(String input);
                        @OneOf(cases={@OneOfCase(type=Bean.class),@OneOfCase(type=Text.class)},
                                onNoMatch=OneOf.OnNoMatch.RETURN_NULL)
                        interface Choice {}
                        class Bean implements Choice { public int id; }
                        enum Text implements Choice { HELLO }
                        @OneOf(discriminatorKey="kind",cases=@OneOfCase(type=KeyedBean.class,when="bean"))
                        interface Keyed {}
                        class KeyedBean implements Keyed { public int id; }
                        class Model {
                            public Optional<UUID> uuid = Optional.empty();
                            public Optional<Choice> choice = Optional.empty();
                            public int tail;
                        }
                    }
                    """.formatted(options)), CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String generated = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains("Optional.ofNullable("), backend);
            assertTrue(generated.contains(".streamGenerator.write("), backend);
            assertTrue(generated.contains("switch (jsonType)"), backend);
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> type = loader.loadClass("fixture.Binder_Impl");
                Class<?> modelType = loader.loadClass("fixture.Binder$Model");
                Object binder = type.getConstructor().newInstance();
                java.lang.reflect.Method raw = type.getMethod("raw", String.class);
                String uuidJson = (String) type.getMethod("uuid", Optional.class).invoke(binder, Optional.of(uuid));
                assertEquals(uuid.toString(), raw.invoke(binder, uuidJson), backend);
                assertEquals(Optional.of(uuid), type.getMethod("uuid", String.class).invoke(binder, uuidJson), backend);
                assertEquals(Optional.empty(), type.getMethod("uuid", String.class).invoke(binder, "null"), backend);
                assertNull(raw.invoke(binder, type.getMethod("uuid", Optional.class).invoke(binder, Optional.empty())), backend);
                assertEquals(Optional.of(instant), type.getMethod("instant", String.class)
                        .invoke(binder, Long.toString(instant.toEpochMilli())), backend);
                String instantJson = (String) type.getMethod("instant", Optional.class).invoke(binder, Optional.of(instant));
                assertEquals(Optional.of(instant), type.getMethod("instant", String.class).invoke(binder, instantJson), backend);
                Object choice = ((Optional<?>) type.getMethod("choice", String.class)
                        .invoke(binder, "{\"id\":4}")).orElseThrow();
                assertEquals(4, choice.getClass().getField("id").get(choice), backend);
                assertEquals(Map.of("id", 4), raw.invoke(binder, type.getMethod("choice", Optional.class)
                        .invoke(binder, Optional.of(choice))), backend);
                assertEquals(Optional.empty(), type.getMethod("choice", String.class).invoke(binder, "true"), backend);
                assertEquals(Optional.empty(), type.getMethod("choice", String.class).invoke(binder, "null"), backend);
                Object keyed = ((Optional<?>) type.getMethod("keyed", String.class)
                        .invoke(binder, "{\"id\":5,\"kind\":\"bean\"}")).orElseThrow();
                assertEquals(5, keyed.getClass().getField("id").get(keyed), backend);
                Object model = type.getMethod("read", String.class)
                        .invoke(binder, "{\"uuid\":null,\"choice\":true,\"tail\":9}");
                assertEquals(Optional.empty(), modelType.getField("uuid").get(model), backend);
                assertEquals(Optional.empty(), modelType.getField("choice").get(model), backend);
                assertEquals(9, modelType.getField("tail").get(model), backend);
                modelType.getField("uuid").set(model, Optional.of(uuid));
                modelType.getField("choice").set(model, Optional.of(choice));
                String document = (String) type.getMethod("write", modelType).invoke(binder, model);
                assertEquals(raw.invoke(binder, document), raw.invoke(binder, new String(
                        (byte[]) type.getMethod("bytes", modelType).invoke(binder, model), StandardCharsets.UTF_8)), backend);
                Object restored = type.getMethod("read", String.class).invoke(binder, document);
                assertEquals(Optional.of(uuid), modelType.getField("uuid").get(restored), backend);
                assertEquals(9, modelType.getField("tail").get(restored), backend);
                Object restoredChoice = ((Optional<?>) modelType.getField("choice").get(restored)).orElseThrow();
                assertEquals(4, restoredChoice.getClass().getField("id").get(restoredChoice), backend);
            }
        }
    }

    @Test
    void writesRegisteredExternalOptionalThroughRuntime() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import java.util.*;
                import com.fasterxml.jackson.databind.JsonNode;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                @CompiledBinder(backend=Backend.JACKSON2) public interface Binder {
                    @Write String write(Optional<JsonNode> value);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Binder_Impl.java").contains("StreamingIO.writeNode("));
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode node = mapper.readTree("{\"id\":4}");
            assertEquals(node, mapper.readTree((String) type.getMethod("write", Optional.class)
                    .invoke(binder, Optional.of(node))));
            assertTrue(mapper.readTree((String) type.getMethod("write", Optional.class)
                    .invoke(binder, Optional.empty())).isNull());
        }
    }
}
