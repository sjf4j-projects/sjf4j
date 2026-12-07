package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOptionalReadTest {

    @Test
    void navigatesWrappedOwnersAndPreservesSelectedRepresentations() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$.name") String name(Optional<Item> root);
                    @GetByPath("$.age") Integer age(Optional<Item> root);
                    @GetByPath("$.age") int primitiveAge(Optional<Item> root);
                    @GetByPath("$.age") Object rawAge(Optional<Item> root);
                    @GetByPath("$.age") OptionalInt wrapperAge(Optional<Item> root);
                    @GetByPath("$[-1]") String last(Optional<Optional<List<String>>> root);
                    @GetByPath("$.name") Object dynamic(Optional<Object> root);
                    @FindByPath("$[*].name") List<String> names(Optional<List<Optional<Item>>> root);
                    @FindByPath("$[::-1]") List<String> reverse(Optional<List<Optional<String>>> root);
                    @FindByPath("$[0,-1]") List<Object> raw(Optional<List<Optional<String>>> root);
                    @FindByPath("$[?(@.age > 18)].name") List<String> adults(Optional<List<Optional<Item>>> root);
                    @FindByPath("$[?(@.age == null)].name") List<String> nullAges(List<Optional<Item>> root);
                    @FindByPath("$[?(@.age)].name") List<String> presentAges(List<Optional<Item>> root);
                    @FindByPath("$[?(@ == null)]") List<Object> emptyFilter(Optional<List<String>> root);
                    @FindByPath("$..age") List<Integer> descendants(Optional<List<Optional<Item>>> root);
                    @FindByPath("$..[0]") List<Object> setDescendants(Optional<Map<String,Object>> root);
                    record Item(String name, OptionalInt age) {}
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains(".orElse(null)"), generated);
        assertTrue(generated.contains(".getAsInt()"), generated);
        assertFalse(generated.contains("JsonPath.parse"), generated);
        assertFalse(generated.contains(".evalTruth("), generated);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Paths_Impl");
            Class<?> item = loader.loadClass("fixture.Paths$Item");
            Object paths = impl.getConstructor().newInstance();
            Object ada = item.getConstructor(String.class, OptionalInt.class).newInstance("Ada", OptionalInt.of(20));
            Object grace = item.getConstructor(String.class, OptionalInt.class).newInstance("Grace", OptionalInt.empty());
            Optional<?> a = Optional.of(ada);
            Optional<?> g = Optional.of(grace);
            assertEquals("Ada", impl.getMethod("name", Optional.class).invoke(paths, a));
            assertNull(impl.getMethod("name", Optional.class).invoke(paths, Optional.empty()));
            assertEquals(20, impl.getMethod("age", Optional.class).invoke(paths, a));
            assertNull(impl.getMethod("age", Optional.class).invoke(paths, g));
            assertEquals(20, impl.getMethod("primitiveAge", Optional.class).invoke(paths, a));
            assertInstanceOf(NodeException.class, assertThrows(InvocationTargetException.class,
                    () -> impl.getMethod("primitiveAge", Optional.class).invoke(paths, g)).getCause());
            assertEquals(OptionalInt.empty(), impl.getMethod("rawAge", Optional.class).invoke(paths, g));
            assertEquals(OptionalInt.empty(), impl.getMethod("wrapperAge", Optional.class).invoke(paths, g));
            assertEquals("b", impl.getMethod("last", Optional.class)
                    .invoke(paths, Optional.of(Optional.of(List.of("a", "b")))));
            assertNull(impl.getMethod("last", Optional.class).invoke(paths, Optional.of(Optional.empty())));
            assertNull(impl.getMethod("dynamic", Optional.class).invoke(paths, Optional.of(Optional.empty())));
            assertEquals("Ada", impl.getMethod("dynamic", Optional.class)
                    .invoke(paths, Optional.of(Optional.of(Map.of("name", "Ada")))));

            List<?> items = List.of(a, Optional.empty(), g);
            assertEquals(List.of("Ada", "Grace"), impl.getMethod("names", Optional.class).invoke(paths, Optional.of(items)));
            assertEquals(List.of("Ada"), impl.getMethod("adults", Optional.class).invoke(paths, Optional.of(items)));
            assertEquals(List.of("Grace"), impl.getMethod("nullAges", List.class).invoke(paths, items));
            assertEquals(List.of("Ada", "Grace"), impl.getMethod("presentAges", List.class).invoke(paths, items));
            assertEquals(List.of(Optional.empty()), impl.getMethod("emptyFilter", Optional.class).invoke(paths, Optional.empty()));
            assertEquals(Arrays.asList(20, null), impl.getMethod("descendants", Optional.class).invoke(paths, Optional.of(items)));
            assertEquals(List.of("x"), impl.getMethod("setDescendants", Optional.class)
                    .invoke(paths, Optional.of(Map.of("set", Optional.of(Set.of("x"))))));

            List<Optional<String>> values = List.of(Optional.of("a"), Optional.empty(), Optional.of("c"));
            assertEquals(Arrays.asList("c", null, "a"), impl.getMethod("reverse", Optional.class)
                    .invoke(paths, Optional.of(values)));
            assertEquals(List.of(Optional.of("a"), Optional.of("c")), impl.getMethod("raw", Optional.class)
                    .invoke(paths, Optional.of(values)));
        }
    }

    @Test
    void dynamicOwnersAndSelectedRepresentationsAgreeWithRuntime() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$.name") Object name(Object root);
                    @GetByPath("$.child.name") Object nested(Map<String,Object> root);
                    @GetByPath("$[0]") Object indexed(Object root);
                    @GetByPath("$.age") int primitive(Item root);
                    @FindByPath("$.child.name") List<Object> find(Map<String,Object> root);
                    @FindByPath("$[*]") List<String> strings(List<Optional<Object>> root);
                    @FindByPath("$[*]") List<Object> raw(List<Optional<Object>> root);
                    record Item(OptionalInt age) {}
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.matches("(?s).*return [a-zA-Z0-9_$]+\\.getAsInt\\(\\);.*"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Paths_Impl");
            Object paths = type.getConstructor().newInstance();
            for (Object root : Arrays.asList(Optional.empty(), OptionalInt.empty(),
                    Optional.of(OptionalInt.empty()), Optional.of(Map.of("name", "Ada")),
                    Optional.of(Optional.of(Map.of("name", Optional.empty()))))) {
                assertEquals(JsonPath.parse("$.name").getNode(root),
                        type.getMethod("name", Object.class).invoke(paths, root));
                Map<String,Object> nested = Map.of("child", root);
                assertEquals(JsonPath.parse("$.child.name").getNode(nested),
                        type.getMethod("nested", Map.class).invoke(paths, nested));
                assertEquals(JsonPath.parse("$.child.name").find(nested, Object.class),
                        type.getMethod("find", Map.class).invoke(paths, nested));
            }
            for (Object root : List.of(Optional.empty(), Optional.of(OptionalInt.empty()),
                    Optional.of(List.of("x")), Optional.of(Optional.of(List.of(Optional.empty()))))) {
                assertEquals(JsonPath.parse("$[0]").getNode(root),
                        type.getMethod("indexed", Object.class).invoke(paths, root));
            }
            List<Optional<Object>> values = List.of(Optional.empty(),
                    Optional.of("a"), Optional.of(Optional.of("b")), Optional.of(Optional.empty()));
            assertEquals(JsonPath.parse("$[*]").find(values, String.class),
                    type.getMethod("strings", List.class).invoke(paths, values));
            assertEquals(values, type.getMethod("raw", List.class).invoke(paths, values));
            Class<?> item = loader.loadClass("fixture.Paths$Item");
            Object present = item.getConstructor(OptionalInt.class).newInstance(OptionalInt.of(7));
            assertEquals(7, type.getMethod("primitive", item).invoke(paths, present));
            Object empty = item.getConstructor(OptionalInt.class).newInstance(OptionalInt.empty());
            assertInstanceOf(NodeException.class, assertThrows(InvocationTargetException.class,
                    () -> type.getMethod("primitive", item).invoke(paths, empty)).getCause());
        }
    }

    @Test
    void mappingSourcePathsShareTransparentReadsAndMissingSemantics() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    @Mapping(target="label", source="$.child.name")
                    Target map(Source source);
                    @Mapping(target="label", source="$.name")
                    Target fromRoot(Optional<Child> source);
                    class Source { public Optional<Child> child = Optional.empty(); }
                    class Child { public String name; }
                    class Target { public Optional<String> label = Optional.of("initial"); }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Class<?> sourceType = loader.loadClass("fixture.Mapper$Source");
            Class<?> childType = loader.loadClass("fixture.Mapper$Child");
            Class<?> targetType = loader.loadClass("fixture.Mapper$Target");
            Object mapper = mapperType.getConstructor().newInstance();
            Object source = sourceType.getConstructor().newInstance();
            Object child = childType.getConstructor().newInstance();
            Object target = mapperType.getMethod("map", sourceType).invoke(mapper, source);
            assertEquals(Optional.of("initial"), targetType.getField("label").get(target));
            sourceType.getField("child").set(source, Optional.of(child));
            target = mapperType.getMethod("map", sourceType).invoke(mapper, source);
            assertEquals(Optional.empty(), targetType.getField("label").get(target));
            childType.getField("name").set(child, "Ada");
            target = mapperType.getMethod("map", sourceType).invoke(mapper, source);
            assertEquals(Optional.of("Ada"), targetType.getField("label").get(target));
            target = mapperType.getMethod("fromRoot", Optional.class).invoke(mapper, Optional.of(child));
            assertEquals(Optional.of("Ada"), targetType.getField("label").get(target));
        }
    }

}
