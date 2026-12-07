package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class CompiledMapperOptionalTest {

    @Test
    void rootAndRecursiveConversions() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    OptionalInt wrap(int source);
                    Integer unwrap(OptionalInt source);
                    int primitive(OptionalInt source);
                    OptionalLong widen(OptionalInt source);
                    OptionalDouble decimal(OptionalLong source);
                    Optional<String> reuse(Optional<String> source);
                    Object retain(Optional<String> source);
                    Optional<List<Long>> list(Optional<List<Integer>> source);
                    List<Optional<Long>> elements(List<Integer> source);
                    Optional<Optional<String>> nested(String source);
                    OptionalLong dynamic(Object source);
                    Optional<Target> structural(Optional<Source> source);
                    class Source { public String label; }
                    class Target { public String label; }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains(".getAsInt()"), generated);
        assertTrue(generated.contains("return OptionalInt.of(source);"), generated);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = mapperType.getConstructor().newInstance();
            assertEquals(OptionalInt.of(7), mapperType.getMethod("wrap", int.class).invoke(mapper, 7));
            assertEquals(7, mapperType.getMethod("unwrap", OptionalInt.class).invoke(mapper, OptionalInt.of(7)));
            assertNull(mapperType.getMethod("unwrap", OptionalInt.class).invoke(mapper, OptionalInt.empty()));
            assertEquals(0, mapperType.getMethod("primitive", OptionalInt.class).invoke(mapper, OptionalInt.empty()));
            assertEquals(OptionalLong.of(7), mapperType.getMethod("widen", OptionalInt.class).invoke(mapper, OptionalInt.of(7)));
            assertEquals(OptionalLong.empty(), mapperType.getMethod("widen", OptionalInt.class).invoke(mapper, (Object) null));
            assertEquals(OptionalDouble.of(8.0), mapperType.getMethod("decimal", OptionalLong.class).invoke(mapper, OptionalLong.of(8)));
            Optional<String> text = Optional.of("x");
            assertSame(text, mapperType.getMethod("reuse", Optional.class).invoke(mapper, text));
            assertSame(text, mapperType.getMethod("retain", Optional.class).invoke(mapper, text));
            assertEquals(Optional.empty(), mapperType.getMethod("reuse", Optional.class).invoke(mapper, (Object) null));
            assertEquals(Optional.of(List.of(1L, 2L)), mapperType.getMethod("list", Optional.class)
                    .invoke(mapper, Optional.of(List.of(1, 2))));
            assertEquals(List.of(Optional.of(1L), Optional.empty()), mapperType.getMethod("elements", List.class)
                    .invoke(mapper, Arrays.asList(1, null)));
            assertEquals(Optional.of(Optional.of("x")), mapperType.getMethod("nested", String.class).invoke(mapper, "x"));
            assertEquals(Optional.empty(), mapperType.getMethod("nested", String.class).invoke(mapper, (Object) null));
            assertEquals(OptionalLong.of(6), mapperType.getMethod("dynamic", Object.class).invoke(mapper, OptionalInt.of(6)));
            assertEquals(OptionalLong.empty(), mapperType.getMethod("dynamic", Object.class).invoke(mapper, Optional.empty()));

            Class<?> sourceType = loader.loadClass("fixture.Mapper$Source");
            Object source = sourceType.getConstructor().newInstance();
            sourceType.getField("label").set(source, "mapped");
            Optional<?> structural = (Optional<?>) mapperType.getMethod("structural", Optional.class)
                    .invoke(mapper, Optional.of(source));
            assertEquals("mapped", structural.get().getClass().getField("label").get(structural.get()));
        }
    }

    @Test
    void preservesMissingAndNullIgnoreForAutomaticAndCreatorMappings() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    Target create(Map<String,Object> source);
                    void set(Target target, Map<String,Object> source);
                    @MappingOptions(nulls=NullValuePolicy.IGNORE)
                    void ignore(Target target, Map<String,Object> source);
                    Record construct(Map<String,Object> source);
                    class Target {
                        public Optional<String> name = Optional.of("initial");
                        public OptionalInt count = OptionalInt.of(9);
                        public Object raw = "initial";
                    }
                    record Record(Optional<String> name, OptionalInt count) {}
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Class<?> targetType = loader.loadClass("fixture.Mapper$Target");
            Class<?> recordType = loader.loadClass("fixture.Mapper$Record");
            Object mapper = mapperType.getConstructor().newInstance();
            Object target = mapperType.getMethod("create", Map.class).invoke(mapper, Map.of());
            assertEquals(Optional.of("initial"), targetType.getField("name").get(target));
            assertEquals(OptionalInt.of(9), targetType.getField("count").get(target));
            Map<String,Object> source = new LinkedHashMap<>();
            source.put("name", null);
            source.put("count", OptionalInt.empty());
            Optional<?> nestedEmpty = Optional.of(Optional.empty());
            source.put("raw", nestedEmpty);
            mapperType.getMethod("ignore", targetType, Map.class).invoke(mapper, target, source);
            assertEquals(Optional.of("initial"), targetType.getField("name").get(target));
            assertEquals(OptionalInt.of(9), targetType.getField("count").get(target));
            assertEquals("initial", targetType.getField("raw").get(target));
            mapperType.getMethod("set", targetType, Map.class).invoke(mapper, target, source);
            assertSame(nestedEmpty, targetType.getField("raw").get(target));
            Optional<?> present = Optional.of("value");
            mapperType.getMethod("ignore", targetType, Map.class).invoke(mapper, target, Map.of("raw", present));
            assertSame(present, targetType.getField("raw").get(target));
            assertEquals(Optional.empty(), targetType.getField("name").get(target));
            assertEquals(OptionalInt.empty(), targetType.getField("count").get(target));
            mapperType.getMethod("set", targetType, Map.class).invoke(mapper, target, Map.of("count", 2));
            assertEquals(OptionalInt.of(2), targetType.getField("count").get(target));
            Object absent = mapperType.getMethod("construct", Map.class).invoke(mapper, Map.of());
            assertNull(recordType.getMethod("name").invoke(absent));
            assertNull(recordType.getMethod("count").invoke(absent));
            Object explicit = mapperType.getMethod("construct", Map.class).invoke(mapper, source);
            assertEquals(Optional.empty(), recordType.getMethod("name").invoke(explicit));
            assertEquals(OptionalInt.empty(), recordType.getMethod("count").invoke(explicit));
        }
    }

    @Test
    void resolvesDynamicWrapperLayersWithoutLosingTargetNesting() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.CompiledMapper;
                @CompiledMapper public interface Mapper {
                    Optional<Target> object(Object source);
                    Optional<List<String>> list(Object source);
                    Optional<Optional<String>> nested(Object source);
                    Optional<Object> retain(Object source);
                    Optional<Target> typed(Optional<Object> source);
                    class Target { public String label; }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = mapperType.getConstructor().newInstance();
            Optional<?> nestedEmpty = Optional.of(Optional.empty());
            Optional<?> nestedObject = Optional.of(Optional.of(Map.of("label", "mapped")));
            assertEquals(Optional.empty(), mapperType.getMethod("object", Object.class).invoke(mapper, nestedEmpty));
            assertEquals(Optional.empty(), mapperType.getMethod("list", Object.class).invoke(mapper, nestedEmpty));
            assertEquals(Optional.empty(), mapperType.getMethod("typed", Optional.class).invoke(mapper, nestedEmpty));
            Optional<?> target = (Optional<?>) mapperType.getMethod("object", Object.class).invoke(mapper, nestedObject);
            assertEquals("mapped", target.get().getClass().getField("label").get(target.get()));
            assertEquals(Optional.of(List.of("x")), mapperType.getMethod("list", Object.class)
                    .invoke(mapper, Optional.of(Optional.of(List.of("x")))));
            assertEquals(Optional.of(Optional.empty()),
                    mapperType.getMethod("nested", Object.class).invoke(mapper, nestedEmpty));
            assertEquals(Optional.of(Optional.of("x")),
                    mapperType.getMethod("nested", Object.class).invoke(mapper, Optional.of(Optional.of("x"))));
            assertEquals(nestedEmpty, mapperType.getMethod("retain", Object.class).invoke(mapper, nestedEmpty));
        }
    }

    @Test
    void rejectsUnresolvedWrapperConstruction() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.annotation.mapping.CompiledMapper;
                @CompiledMapper public interface Mapper {
                    Optional<? extends Number> convert(String source);
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("Optional target content type is not writable"),
                result.diagnostics());
    }
}
