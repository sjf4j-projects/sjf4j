package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.net.URLClassLoader;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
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
    void projectsDynamicWrappedChildrenBeforeStructuralConversion() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Objects.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Objects {
                    List<Item> items(List<Object> source);
                    Optional<List<Item>> wrapped(Optional<List<Object>> source);
                    Mutable create(Object source);
                    @Mapping(target="name", source="$.child.name")
                    void update(Mutable target, Map<String,Object> source);
                    record Item(String name) {}
                    class Mutable {
                        public String name = "initial";
                        public String label = "initial";
                    }
                }
                """,
                "fixture/Arrays.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Arrays {
                    List<List<Integer>> lists(List<Object> source);
                    @MappingOptions(arrays=ArrayPolicy.ADD)
                    void append(List<Integer> target, Object source);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Objects_Impl.java");
        int start = generated.indexOf(" create(");
        int end = generated.indexOf("@Override", start + 1);
        assertTrue(start >= 0, generated);
        String create = generated.substring(start, end < 0 ? generated.length() : end);
        String guard = "Optionals.isNullOrEmpty(";
        assertTrue(create.contains(guard), create);
        assertEquals(create.indexOf(guard), create.lastIndexOf(guard), create);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> objects = loader.loadClass("fixture.Objects_Impl");
            Class<?> item = loader.loadClass("fixture.Objects$Item");
            Object mapper = objects.getConstructor().newInstance();
            Object existing = item.getConstructor(String.class).newInstance("existing");
            List<Object> source = List.of(Optional.of(Optional.of(Map.of("name", "mapped"))),
                    Optional.of(existing), Optional.of(Optional.empty()), OptionalInt.empty());
            List<?> mapped = (List<?>) objects.getMethod("items", List.class).invoke(mapper, source);
            assertEquals(item.getConstructor(String.class).newInstance("mapped"), mapped.get(0));
            assertSame(existing, mapped.get(1));
            assertNull(mapped.get(2));
            assertNull(mapped.get(3));
            assertEquals(Optional.of(mapped), objects.getMethod("wrapped", Optional.class)
                    .invoke(mapper, Optional.of(source)));
            assertNull(objects.getMethod("create", Object.class).invoke(mapper, Optional.empty()));
            Object root = objects.getMethod("create", Object.class).invoke(mapper,
                    Optional.of(Optional.of(Map.of("name", "mapped", "label", "present"))));
            assertEquals("mapped", root.getClass().getField("name").get(root));
            assertEquals("present", root.getClass().getField("label").get(root));

            Class<?> mutable = loader.loadClass("fixture.Objects$Mutable");
            Object target = mutable.getConstructor().newInstance();
            objects.getMethod("update", mutable, Map.class)
                    .invoke(mapper, target, Map.of("child", Optional.empty()));
            assertEquals("initial", mutable.getField("name").get(target));
            objects.getMethod("update", mutable, Map.class)
                    .invoke(mapper, target, Map.of("child", Optional.of(Map.of("name", "changed"))));
            assertEquals("changed", mutable.getField("name").get(target));

            Class<?> arrays = loader.loadClass("fixture.Arrays_Impl");
            Object arrayMapper = arrays.getConstructor().newInstance();
            List<Object> nested = List.of(Optional.of(List.of(1, 2)), Optional.empty(),
                    Optional.of(OptionalInt.empty()));
            assertEquals(Sjf4j.global().convert(nested, new TypeReference<List<List<Integer>>>() {}),
                    arrays.getMethod("lists", List.class).invoke(arrayMapper, nested));
            List<Integer> values = new ArrayList<>(List.of(1));
            arrays.getMethod("append", List.class, Object.class).invoke(arrayMapper, values, Optional.empty());
            assertEquals(List.of(1), values);
            arrays.getMethod("append", List.class, Object.class)
                    .invoke(arrayMapper, values, Optional.of(List.of(2, 3)));
            assertEquals(List.of(1, 2, 3), values);
        }
    }

    @Test
    void composesLocalCodecsWithContainersAndCreatorArguments() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                import org.sjf4j.annotation.node.NodeValue;
                import org.sjf4j.value.ValueCodec;
                @CompiledMapper public interface Mapper {
                    record Tag(String text) {}
                    @NodeValue(defaultCodec=true, format="tag")
                    ValueCodec<Tag,String> TAG = new ValueCodec.SimpleValueCodec<>(
                            Tag.class, String.class, t -> t.text(), Tag::new);
                    record Source(Optional<List<String>> tags) {}
                    record Target(Optional<List<Tag>> tags) {}
                    Target decode(Source source);
                    Source encode(Target source);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("TAG.rawToValue("), generated);
        assertTrue(generated.contains("TAG.valueToRaw("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Mapper_Impl");
            Class<?> source = loader.loadClass("fixture.Mapper$Source");
            Class<?> target = loader.loadClass("fixture.Mapper$Target");
            Object mapper = type.getConstructor().newInstance();
            Object input = source.getConstructor(Optional.class).newInstance(
                    Optional.of(Arrays.asList("a", null, "b")));
            Object decoded = type.getMethod("decode", source).invoke(mapper, input);
            assertEquals(input, type.getMethod("encode", target).invoke(mapper, decoded));
            Object absent = source.getConstructor(Optional.class).newInstance(Optional.empty());
            assertEquals(Optional.empty(), target.getMethod("tags").invoke(
                    type.getMethod("decode", source).invoke(mapper, absent)));
        }
    }

    @Test
    void updatesExistingRootsThroughOptionalSources() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    void update(Target target, Optional<Source> source);
                    void updateMapSource(Target target, Optional<Map<String,Object>> source);
                    @MappingOptions(arrays=ArrayPolicy.ADD)
                    void append(List<Long> target, Optional<List<Integer>> source);
                    @MappingOptions(objects=ObjectPolicy.PUT_IF_ABSENT)
                    void absent(Map<String,Optional<String>> target, Optional<Map<String,String>> source);
                    @MappingOptions(objects=ObjectPolicy.PUT_IF_PRESENT)
                    void present(Map<String,Optional<String>> target, Optional<Map<String,String>> source);
                    @MappingOptions(objects=ObjectPolicy.PUT_IF_ABSENT)
                    void property(Holder target, Holder source);
                    class Source { public String label; }
                    class Target {
                        public String label = "initial";
                        public Optional<String> text = Optional.of("initial");
                    }
                    class Holder {
                        public Map<String,Optional<String>> values = new LinkedHashMap<>();
                    }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Class<?> targetType = loader.loadClass("fixture.Mapper$Target");
            Class<?> sourceType = loader.loadClass("fixture.Mapper$Source");
            Class<?> holderType = loader.loadClass("fixture.Mapper$Holder");
            Object mapper = mapperType.getConstructor().newInstance();
            Object target = targetType.getConstructor().newInstance();
            mapperType.getMethod("update", targetType, Optional.class).invoke(mapper, target, Optional.empty());
            assertEquals("initial", targetType.getField("label").get(target));
            Object source = sourceType.getConstructor().newInstance();
            sourceType.getField("label").set(source, "updated");
            mapperType.getMethod("update", targetType, Optional.class).invoke(mapper, target, Optional.of(source));
            assertEquals("updated", targetType.getField("label").get(target));
            mapperType.getMethod("updateMapSource", targetType, Optional.class)
                    .invoke(mapper, target, Optional.of(Map.of("text", "mapped")));
            assertEquals("updated", targetType.getField("label").get(target));
            assertEquals(Optional.of("mapped"), targetType.getField("text").get(target));
            Map<String,Object> explicitNull = new LinkedHashMap<>();
            explicitNull.put("label", null);
            explicitNull.put("text", null);
            mapperType.getMethod("updateMapSource", targetType, Optional.class)
                    .invoke(mapper, target, Optional.of(explicitNull));
            assertNull(targetType.getField("label").get(target));
            assertEquals(Optional.empty(), targetType.getField("text").get(target));

            List<Long> list = new ArrayList<>(List.of(1L));
            mapperType.getMethod("append", List.class, Optional.class).invoke(mapper, list, Optional.empty());
            assertEquals(List.of(1L), list);
            mapperType.getMethod("append", List.class, Optional.class)
                    .invoke(mapper, list, Optional.of(List.of(2, 3)));
            assertEquals(List.of(1L, 2L, 3L), list);

            Map<String,Optional<String>> values = new LinkedHashMap<>();
            values.put("empty", Optional.empty());
            values.put("present", Optional.of("old"));
            Map<String,String> incoming = Map.of("empty", "new", "present", "new", "missing", "new");
            mapperType.getMethod("present", Map.class, Optional.class)
                    .invoke(mapper, values, Optional.of(incoming));
            assertEquals(Optional.empty(), values.get("empty"));
            assertEquals(Optional.of("new"), values.get("present"));
            assertFalse(values.containsKey("missing"));
            mapperType.getMethod("absent", Map.class, Optional.class)
                    .invoke(mapper, values, Optional.of(incoming));
            assertEquals(Map.of("empty", Optional.of("new"), "present", Optional.of("new"),
                    "missing", Optional.of("new")), values);

            Object holder = holderType.getConstructor().newInstance();
            Object other = holderType.getConstructor().newInstance();
            Map<String,Optional<String>> holderValues = new LinkedHashMap<>();
            holderValues.put("empty", Optional.empty());
            holderType.getField("values").set(holder, holderValues);
            holderType.getField("values").set(other, Map.of("empty", Optional.of("new")));
            mapperType.getMethod("property", holderType, holderType).invoke(mapper, holder, other);
            assertEquals(Optional.of("new"), holderValues.get("empty"));
        }
    }

    @Test
    void strictWrapperConversionAgreesWithRuntimeButRawCastDoesNotConvert() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.Optional;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    Optional<String> strict(Object source);
                    @MappingOptions(dynamics=DynamicPolicy.CAST)
                    Optional<String> cast(Object source);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = type.getConstructor().newInstance();
            TypeReference<Optional<String>> target = new TypeReference<Optional<String>>() {};
            for (Object input : Arrays.asList(null, "text", Optional.empty(), Optional.of("text"))) {
                assertEquals(Sjf4j.global().convert(input, target),
                        type.getMethod("strict", Object.class).invoke(mapper, input));
            }
            Optional<String> value = Optional.of("raw");
            assertSame(value, type.getMethod("cast", Object.class).invoke(mapper, value));
            assertNull(type.getMethod("cast", Object.class).invoke(mapper, (Object) null));
            assertInstanceOf(ClassCastException.class, assertThrows(InvocationTargetException.class,
                    () -> type.getMethod("cast", Object.class).invoke(mapper, "raw")).getCause());
        }
    }

    @Test
    void rejectsContainerUpdatePolicyOnOptionalValueTarget() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @Mapping(target="values", array=ArrayPolicy.ADD)
                    void update(Target target, Target source);
                    class Target { public Optional<List<String>> values; }
                }
                """), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("container update policies do not apply"), result.diagnostics());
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

    @Test
    void dynamicWrappedPathReadsLeafAndPresenceOnce() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.Map;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @Mapping(target="name", source="$.child.name")
                    @Mapping(target="city", source="$.items[-1]")
                    Target map(Map<String,Object> source);
                    class Target {
                        public Object name = "initial";
                        public Object city = "initial";
                    }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(generated.contains("new org.sjf4j.node.NodeWalker.Access()"), generated);

        class CountingMap extends LinkedHashMap<String,Object> {
            int reads;
            int contains;
            @Override public Object get(Object key) { reads++; return super.get(key); }
            @Override public boolean containsKey(Object key) { contains++; return super.containsKey(key); }
        }
        class CountingList extends ArrayList<Object> {
            int reads;
            int sizes;
            @Override public Object get(int index) { reads++; return super.get(index); }
            @Override public int size() { sizes++; return super.size(); }
        }

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = type.getConstructor().newInstance();
            java.lang.reflect.Method method = type.getMethod("map", Map.class);
            for (int shape = 0; shape < 3; shape++) {
                CountingMap child = new CountingMap();
                CountingList items = new CountingList();
                if (shape < 2) {
                    child.put("name", shape == 0 ? "Ada" : null);
                    items.add(shape == 0 ? "London" : null);
                }
                Object target = method.invoke(mapper, Map.of(
                        "child", Optional.of(Optional.of(child)),
                        "items", Optional.of(items)));
                assertEquals(shape == 0 ? "Ada" : shape == 1 ? null : "initial",
                        target.getClass().getField("name").get(target));
                assertEquals(shape == 0 ? "London" : shape == 1 ? null : "initial",
                        target.getClass().getField("city").get(target));
                assertEquals(1, child.reads);
                assertEquals(shape == 0 ? 0 : 1, child.contains);
                assertEquals(1, items.sizes);
                assertEquals(shape < 2 ? 1 : 0, items.reads);
            }
            // Non-List indexed owners use the strict NodeWalker fallback.
            Object arrayNull = method.invoke(mapper, Map.of("items", new Object[]{null}));
            assertNull(arrayNull.getClass().getField("city").get(arrayNull));
            Object arrayMissing = method.invoke(mapper, Map.of("items", new Object[0]));
            assertEquals("initial", arrayMissing.getClass().getField("city").get(arrayMissing));

            Object target = method.invoke(mapper, Map.of("child", Optional.empty(),
                    "items", Optional.of(Optional.empty())));
            assertEquals("initial", target.getClass().getField("name").get(target));
            assertEquals("initial", target.getClass().getField("city").get(target));
            InvocationTargetException ex = assertThrows(InvocationTargetException.class,
                    () -> method.invoke(mapper, Map.of("child", Optional.of(List.of()))));
            assertInstanceOf(org.sjf4j.exception.NodeException.class, ex.getCause());
        }
    }


    @Test
    void automaticAndRecursivePresenceReadOnce() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    Target create(Map<String,Object> source);
                    void update(Target target, Map<String,Object> source);
                    List<Nested> nested(List<Map<String,Object>> source);
                    List<Item> records(List<Map<String,Object>> source);
                    class Target { public String name = "initial"; }
                    class Nested { public Optional<String> name = Optional.of("initial"); }
                    record Item(Optional<String> name) {}
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        class CountingMap extends LinkedHashMap<String,Object> {
            int reads;
            int contains;
            @Override public Object get(Object key) { reads++; return super.get(key); }
            @Override public boolean containsKey(Object key) { contains++; return super.containsKey(key); }
            void reset() { reads = 0; contains = 0; }
            void verify(int shape) {
                assertEquals(1, reads);
                assertEquals(shape == 0 ? 0 : 1, contains);
                reset();
            }
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Class<?> targetType = loader.loadClass("fixture.Mapper$Target");
            Object mapper = mapperType.getConstructor().newInstance();
            for (int shape = 0; shape < 3; shape++) {
                CountingMap source = new CountingMap();
                if (shape < 2) source.put("name", shape == 0 ? "Ada" : null);
                String expected = shape == 0 ? "Ada" : shape == 1 ? null : "initial";
                Object target = mapperType.getMethod("create", Map.class).invoke(mapper, source);
                assertEquals(expected, targetType.getField("name").get(target));
                source.verify(shape);
                target = targetType.getConstructor().newInstance();
                mapperType.getMethod("update", targetType, Map.class).invoke(mapper, target, source);
                assertEquals(expected, targetType.getField("name").get(target));
                source.verify(shape);
                Object nested = ((List<?>) mapperType.getMethod("nested", List.class)
                        .invoke(mapper, List.of(source))).get(0);
                assertEquals(Optional.ofNullable(expected), nested.getClass().getField("name").get(nested));
                source.verify(shape);
                Object record = ((List<?>) mapperType.getMethod("records", List.class)
                        .invoke(mapper, List.of(source))).get(0);
                assertEquals(shape == 2 ? null : Optional.ofNullable(expected),
                        record.getClass().getMethod("name").invoke(record));
                source.verify(shape);
            }
        }
    }


    @Test
    void typedIndexedPresenceUsesOneBoundsCheck() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @Mapping(target="name", source="$[-1]")
                    Target last(List<String> source);
                    @Mapping(target="name", source="$[0]")
                    Target first(String[] source);
                    class Target { public Optional<String> name = Optional.of("initial"); }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        class CountingList extends ArrayList<String> {
            int sizes;
            int reads;
            @Override public int size() { sizes++; return super.size(); }
            @Override public String get(int index) { reads++; return super.get(index); }
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = type.getConstructor().newInstance();
            for (int shape = 0; shape < 3; shape++) {
                CountingList list = new CountingList();
                if (shape < 2) list.add(shape == 0 ? "Ada" : null);
                Optional<String> expected = shape == 2 ? Optional.of("initial")
                        : Optional.ofNullable(shape == 0 ? "Ada" : null);
                Object target = type.getMethod("last", List.class).invoke(mapper, list);
                assertEquals(expected, target.getClass().getField("name").get(target));
                assertEquals(1, list.sizes);
                assertEquals(shape < 2 ? 1 : 0, list.reads);
                String[] array = shape == 2 ? new String[0] : new String[]{shape == 0 ? "Ada" : null};
                target = type.getMethod("first", String[].class).invoke(mapper, (Object) array);
                assertEquals(expected, target.getClass().getField("name").get(target));
            }
        }
    }

}
